<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\comment\notifications\NewComment;
use humhub\modules\notification\models\Notification;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\space\notifications\ApprovalRequestAccepted;
use humhub\modules\space\notifications\ApprovalRequestDeclined;
use humhub\modules\user\models\User;
use humhub\modules\user\notifications\Mentioned;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\DiscussionCard;
use Yii;
use yii\web\Response;

class InboxController extends Controller
{
    protected $access = ControllerAccess::class;

    private const TYPES = [
        NewComment::class, Mentioned::class, ApprovalRequestAccepted::class, ApprovalRequestDeclined::class,
    ];

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet && !$request->isPost) {
            $response->headers->set('Allow', 'GET, POST');
            return $this->fail(405, 'method');
        }
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            return $this->fail(401, 'sign-in');
        }
        $query = Notification::find()->where([
            'user_id' => $viewer->id,
            'send_web_notifications' => 1,
            'class' => self::TYPES,
        ])->with('originator');
        if ($request->isPost) {
            $id = $request->post('id');
            if (!$this->validId($id)) {
                return $this->fail(400, 'invalid-id');
            }
            $record = $query->andWhere(['id' => (int) $id])->one();
            $entry = $record ? $this->entry($record, $viewer, true) : null;
            if ($entry === null) {
                return $this->fail(404, 'not-found');
            }
            $record->getBaseModel()->markAsSeen();
            return ['version' => 1, 'url' => $entry['url'], 'discussion' => $entry['discussion'],
                'parent' => $entry['parent'], 'csrf' => $request->getCsrfToken()];
        }

        $before = $request->get('before');
        if ($before !== null && !$this->validId($before)) {
            return $this->fail(400, 'invalid-cursor');
        }
        if ($before !== null) {
            $query->andWhere(['<', 'id', (int) $before]);
        }
        $records = $query->orderBy(['id' => SORT_DESC])->limit(21)->all();
        $items = [];
        foreach (array_slice($records, 0, 20) as $record) {
            $entry = $this->entry($record, $viewer);
            if ($entry !== null) {
                unset($entry['url'], $entry['discussion'], $entry['parent']);
                $items[] = $entry;
            }
        }
        return [
            'version' => 1, 'items' => $items,
            'next' => count($records) > 20 ? (int) $records[19]->id : null,
            'csrf' => $request->getCsrfToken(),
        ];
    }

    private function entry(Notification $record, User $viewer, bool $open = false): ?array
    {
        $actor = $record->originator;
        if (!ReadablePost::allowsAuthor($actor, $viewer)) {
            return null;
        }
        $source = $record->getSourceObject();
        $url = null;
        $discussion = $parent = null;
        if ($record->class === ApprovalRequestAccepted::class || $record->class === ApprovalRequestDeclined::class) {
            if (!$source instanceof Space || !Space::find()->visible()->filterBlockedSpaces()
                ->andWhere(['space.id' => $source->id])->exists()
                || ((int) $source->visibility === Space::VISIBILITY_NONE && !$source->isMember($viewer->id))) {
                return null;
            }
            $approved = $record->class === ApprovalRequestAccepted::class;
            $label = $approved ? 'Club request approved' : 'Club request declined';
            $detail = $source->name;
            $url = $source->getUrl();
        } else {
            if ((!$source instanceof Comment && !$source instanceof Post)
                || ($source instanceof Comment && !ReadablePost::allowsAuthor($source->createdBy, $viewer))) {
                return null;
            }
            $post = ReadablePost::find((int) $source->content->id, $viewer);
            if ($post === null) {
                return null;
            }
            $label = $record->class === Mentioned::class ? 'Mentioned you' : 'Replied to a discussion';
            $detail = $actor->displayName;
            $url = $source instanceof Comment ? $source->getUrl() : $post->content->getUrl();
            if ($open) {
                $contentId = (int) $post->content->id;
                $discussion = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, $contentId));
                if ($source instanceof Comment) {
                    $branch = $source->parent_comment_id === null ? $source : Comment::findOne([
                        'id' => (int) $source->parent_comment_id, 'content_id' => $contentId, 'parent_comment_id' => null,
                    ]);
                    if ($branch !== null && ReadablePost::allowsAuthor($branch->createdBy, $viewer)) {
                        $parent = (int) $branch->id;
                    }
                }
            }
        }
        return ['id' => (int) $record->id, 'title' => $label, 'detail' => $detail,
            'seen' => (bool) $record->seen, 'url' => $url, 'discussion' => $discussion, 'parent' => $parent];
    }

    private function validId($id): bool
    {
        return is_string($id) && ctype_digit($id) && (int) $id > 0;
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
