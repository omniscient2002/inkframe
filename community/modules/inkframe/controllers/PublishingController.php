<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\content\models\Content;
use humhub\modules\content\permissions\CreatePublicContent;
use humhub\modules\post\models\Post;
use humhub\modules\post\Module as PostModule;
use humhub\modules\space\models\Space;
use humhub\modules\topic\services\TopicService;
use humhub\modules\topic\models\Topic;
use humhub\modules\content\services\ContentTagService;
use Yii;
use yii\db\IntegrityException;
use yii\db\Query;
use inkframe\community\services\PostSpoiler;
use yii\web\Response;

class PublishingController extends Controller
{
    protected $access = ControllerAccess::class;

    public static function composer(Space $space): ?array
    {
        if (!$space->isMember(Yii::$app->user->id)
            || !(new Post($space))->content->canEdit()) {
            return null;
        }
        $topicSettings = TopicService::instance($space);
        $topics = $topicSettings->isHidden() ? [] : self::topics($space)
            ->select(['content_tag.id', 'content_tag.name'])->orderBy(['content_tag.name' => SORT_ASC, 'content_tag.id' => SORT_ASC])
            ->limit(100)->asArray()->all();
        if ($topicSettings->isRequired() && $topics === []) {
            return null;
        }
        return [
            'topics' => array_map(static fn($topic) => ['id' => (int) $topic['id'], 'name' => $topic['name']], $topics),
            'topicRequired' => $topicSettings->isRequired(),
            'public' => (int) $space->visibility !== Space::VISIBILITY_NONE && $space->can(CreatePublicContent::class),
            'publicLabel' => (int) $space->visibility === Space::VISIBILITY_ALL
                ? 'Anyone who can access this community'
                : 'Signed-in community members',
            'spoilers' => true,
            'titleRequired' => Yii::$app->getModule('post')->getTitleMode() === PostModule::TITLE_MODE_REQUIRED,
        ];
    }

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isPost) {
            $response->headers->set('Allow', 'POST');
            return $this->fail(405, 'method');
        }
        $member = Yii::$app->user->identity;
        if ($member === null) {
            return $this->fail(401, 'sign-in');
        }

        $id = $request->post('club');
        $token = $request->post('requestId');
        $audience = $request->post('audience');
        $text = $request->post('text');
        $title = $request->post('title', '');
        $spoiler = $request->post('spoiler', '0');
        $topicId = $request->post('topic');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || !is_string($token) || !preg_match('/\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z/', $token)
            || !in_array($audience, ['members', 'public'], true) || !in_array($spoiler, ['0', '1'], true)
            || !is_string($text) || trim($text) === '' || mb_strlen($text) > 4000
            || !is_string($title) || mb_strlen($title) > 120
            || ($topicId !== null && (!is_string($topicId) || !ctype_digit($topicId) || (int) $topicId < 1))) {
            return $this->fail(400, 'invalid-post');
        }

        $space = Space::find()->visible()->filterBlockedSpaces()->andWhere(['space.id' => (int) $id])->one();
        if ($space === null) {
            return $this->fail(404, 'not-found');
        }
        $options = self::composer($space);
        if ($options === null || ($audience === 'public' && !$options['public'])) {
            return $this->fail(403, 'audience-or-membership');
        }
        if ($options['titleRequired'] && trim($title) === '') {
            return $this->fail(400, 'title-required');
        }

        $topic = null;
        if ($topicId !== null && !TopicService::instance($space)->isHidden()) {
            $topic = self::topics($space)->andWhere(['content_tag.id' => (int) $topicId])->one();
        }
        if (($options['topicRequired'] || $topicId !== null) && $topic === null) {
            return $this->fail(400, 'invalid-topic');
        }
        $key = ['user_id' => $member->id, 'request_id' => $token];
        $identity = [(int) $space->id, $audience, $title, $text];
        if ($spoiler === '1') {
            $identity[] = 'spoiler';
        }
        if ($topic !== null) {
            $identity[] = ['topic' => (int) $topic->id];
        }
        $fingerprint = hash('sha256', json_encode($identity, JSON_THROW_ON_ERROR));
        try {
            return Yii::$app->db->transaction(function ($db) use ($key, $fingerprint, $audience, $title, $text, $space, $spoiler, $topic) {
                $db->createCommand()->insert('{{%inkframe_post_request}}', $key + ['fingerprint' => $fingerprint])->execute();

                $visibility = $audience === 'public' ? Content::VISIBILITY_PUBLIC : Content::VISIBILITY_PRIVATE;
                $post = new Post($space, $visibility);
                // Escape Markdown syntax because this composer accepts plain text.
                $post->message = preg_replace('/[\x21-\x2f\x3a-\x40\x5b-\x60\x7b-\x7e]/u', '\\\\$0', trim($text));
                $post->title = trim($title);
                if (!$post->save() || (int) $post->content->visibility !== $visibility) {
                    throw new \DomainException('Could not save the post with the requested audience.');
                }
                if ($topic !== null) {
                    (new ContentTagService($post->content))->addTags([$topic]);
                    if (!Topic::findByContent($post->content)->andWhere(['content_tag.id' => $topic->id])->exists()) {
                        throw new \DomainException('Could not assign the selected topic.');
                    }
                }
                $contentId = (int) $post->content->id;
                if ($spoiler === '1') {
                    $db->createCommand()->insert(PostSpoiler::TABLE, ['content_id' => $contentId])->execute();
                }
                $db->createCommand()->update('{{%inkframe_post_request}}', ['content_id' => $contentId], $key)->execute();
                Yii::$app->response->statusCode = 201;
                return ['version' => 1, 'id' => $contentId];
            });
        } catch (IntegrityException $error) {
            $receipt = (new Query())->from('{{%inkframe_post_request}}')->where($key)->one();
            if ($receipt === false) {
                throw $error;
            }
            if (!hash_equals($receipt['fingerprint'], $fingerprint)) {
                return $this->fail(409, 'request-already-used');
            }
            return ['version' => 1, 'id' => (int) $receipt['content_id']];
        } catch (\DomainException) {
            return $this->fail(422, 'could-not-publish');
        }
    }

    private static function topics(Space $space): \yii\db\ActiveQuery
    {
        return Topic::find()->andWhere(['or', ['content_tag.contentcontainer_id' => null],
            ['content_tag.contentcontainer_id' => $space->contentcontainer_id]]);
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
