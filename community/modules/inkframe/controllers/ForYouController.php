<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\content\models\Content;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\user\models\User;
use inkframe\community\services\DiscoveryRanking;
use inkframe\community\services\DiscussionCard;
use inkframe\community\services\PostSpoiler;
use inkframe\community\services\ReadablePost;
use Yii;
use yii\db\Query;
use yii\web\Response;

class ForYouController extends Controller
{
    protected $access = ControllerAccess::class;
    private const HIDDEN = '{{%inkframe_hidden_recommendation}}';
    private const MUTED_CLUBS = '{{%inkframe_muted_recommendation_club}}';

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet && !$request->isPost) {
            $response->setStatusCode(405);
            $response->headers->set('Allow', 'GET, POST');
            return ['error' => 'method'];
        }
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            $response->setStatusCode(401);
            return ['error' => 'sign-in'];
        }

        if ($request->isPost) {
            $id = $request->post('id');
            $hidden = $request->post('hidden');
            $kind = $request->post('kind', 'post');
            if (!is_string($id) || !ctype_digit($id) || (int) $id < 1 || (int) $id > 2147483647
                || !in_array($hidden, ['0', '1'], true) || !in_array($kind, ['post', 'club'], true)) {
                $response->setStatusCode(400);
                return ['error' => 'invalid-preference'];
            }
            $clubPreference = $kind === 'club';
            $table = $clubPreference ? self::MUTED_CLUBS : self::HIDDEN;
            $column = $clubPreference ? 'space_id' : 'content_id';
            $key = ['user_id' => (int) $viewer->id, $column => (int) $id];
            $command = Yii::$app->db->createCommand();
            if ($hidden === '1') {
                if ($clubPreference) {
                    $allowed = self::visiblePublicClubs()->andWhere(['space.id' => (int) $id])->exists();
                } else {
                    $post = ReadablePost::find((int) $id, $viewer);
                    $allowed = $post !== null && self::eligible($post);
                }
                if (!$allowed) {
                    $response->setStatusCode(404);
                    return ['error' => 'not-found'];
                }
                $command->upsert($table, $key, false)->execute();
            } else {
                $command->delete($table, $key)->execute();
            }
            return ['version' => 1, 'hidden' => $hidden === '1'];
        }

        $interests = (new Query())->from('{{%inkframe_interest}}')->select('topic')
            ->where(['user_id' => $viewer->id])->column();
        $muted = (new Query())->from('{{%inkframe_discovery_preference}}')->select('muted_topics')
            ->where(['user_id' => $viewer->id])->scalar();
        $muted = explode(',', (string) $muted);
        $interests = array_diff($interests, $muted);
        $mutedClubs = (new Query())->from(self::MUTED_CLUBS)->select('space_id')->where(['user_id' => $viewer->id]);
        $now = time();
        $query = Post::find()->readable()
            ->innerJoin(['club_search' => Space::tableName()], 'club_search.id = space.id')
            ->andWhere([
                'club_search.visibility' => Space::VISIBILITY_ALL,
                'club_search.status' => Space::STATUS_ENABLED,
                'content.state' => Content::STATE_PUBLISHED, 'content.visibility' => Content::VISIBILITY_PUBLIC,
                'user.status' => User::STATUS_ENABLED,
            ])
            ->andWhere(['<>', 'content.created_by', $viewer->id])
            ->andWhere(['not in', 'club_search.id', $mutedClubs])
            ->andWhere(['not in', 'content.id', (new Query())->from(self::HIDDEN)
                ->select('content_id')->where(['user_id' => $viewer->id])])
            ->andWhere(['between', 'content.created_at', gmdate('Y-m-d H:i:s', $now - 7 * 86400), gmdate('Y-m-d H:i:s', $now)])
            ->andWhere(['not exists', (new Query())->from(['spoiler' => PostSpoiler::TABLE])->where('spoiler.content_id = content.id')])
            ->orderBy(['content.id' => SORT_DESC]);

        $candidates = [];
        foreach ((clone $query)->limit(50)->all() as $post) {
            $candidates[$post->content->id] = $post;
        }
        foreach ($interests as $interest) {
            $label = DiscoveryRanking::TOPICS[$interest] ?? null;
            if ($label === null) {
                continue;
            }
            $pool = (clone $query)->andWhere(['or', ['like', 'club_search.name', $label], ['like', 'post.title', $label]]);
            foreach ($pool->limit(12)->all() as $post) {
                $candidates[$post->content->id] = $post;
            }
        }

        $ranked = [];
        foreach ($candidates as $id => $candidate) {
            $post = ReadablePost::find((int) $id, $viewer);
            if ($post === null || !self::eligible($post)) {
                continue;
            }
            $content = $post->content;
            $club = $content->container;
            $card = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, (int) $id));
            if ($card['spoiler']) {
                continue;
            }
            $topicText = implode(' ', [$club->name, $card['title'], ...$club->getTags(), ...$card['labels']]);
            $matches = [];
            foreach (DiscoveryRanking::TOPICS as $key => $label) {
                if (preg_match('/(?<![\pL\pN])' . preg_quote($label, '/') . '(?![\pL\pN])/iu', $topicText)) {
                    $matches[] = $key;
                }
            }
            if (array_intersect($matches, $muted)) {
                continue;
            }
            $match = array_values(array_intersect($matches, $interests));
            $created = strtotime((string) $content->created_at . ' UTC') ?: 0;
            $age = max(0, $now - $created);
            $approval = ($card['likes'] + 2) / (4 + 2 * $card['likes'] - $card['score']);
            $score = ($match ? .45 + .10 * min(2, count($match) - 1) : 0)
                + .30 * $approval + .25 * pow(0.5, $age / (2 * 86400));
            $card['recommendationClubId'] = (int) $club->id;
            $card['recommendationReason'] = $match ? 'Matches your interest in ' . DiscoveryRanking::TOPICS[$match[0]]
                : 'Recent public discussion';
            $ranked[] = ['card' => $card, 'score' => $score, 'club' => (int) $club->id, 'author' => (int) $content->created_by];
        }
        usort($ranked, static fn($a, $b) => ($b['score'] <=> $a['score']) ?: ($b['card']['id'] <=> $a['card']['id']));
        $posts = $deferred = $clubCounts = $authors = [];
        foreach ($ranked as $entry) {
            $club = $entry['club'];
            $author = $entry['author'];
            if (isset($authors[$author]) || ($clubCounts[$club] ?? 0) >= 2) {
                $deferred[] = $entry['card'];
                continue;
            }
            $posts[] = $entry['card'];
            $authors[$author] = true;
            $clubCounts[$club] = ($clubCounts[$club] ?? 0) + 1;
        }
        $mutedIds = (clone $mutedClubs)->orderBy('space_id')->limit(100)->column();
        $visibleClubs = self::visiblePublicClubs()->andWhere(['space.id' => $mutedIds])->indexBy('id')->all();
        return [
            'mutedClubs' => array_map(static fn($id) => [
                'id' => (int) $id, 'name' => $visibleClubs[$id]->name ?? 'Unavailable club',
            ], $mutedIds),
            'version' => 1, 'algorithm' => 'for-you-interests-v1',
            'posts' => array_slice(array_merge($posts, $deferred), 0, 20),
            'next' => null, 'csrf' => $request->getCsrfToken(),
        ];
    }

    private static function visiblePublicClubs(): \yii\db\ActiveQuery
    {
        return Space::find()->visible()->filterBlockedSpaces()->andWhere([
            'space.visibility' => Space::VISIBILITY_ALL, 'space.status' => Space::STATUS_ENABLED,
        ]);
    }

    private static function eligible(Post $post): bool
    {
        $content = $post->content;
        $club = $content->container;
        return $club instanceof Space && (int) $club->visibility === Space::VISIBILITY_ALL
            && (int) $club->status === Space::STATUS_ENABLED
            && (int) $content->visibility === Content::VISIBILITY_PUBLIC;
    }
}
