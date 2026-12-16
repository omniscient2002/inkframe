<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\content\models\Content;
use humhub\modules\dashboard\stream\DashboardStreamQuery;
use humhub\modules\like\services\LikeService;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\user\models\User;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\PostVote;
use inkframe\community\services\PostSpoiler;
use Yii;
use yii\db\Expression;
use yii\db\Query;
use yii\helpers\Url;
use yii\web\Response;

class FeedController extends Controller
{
    protected $access = ControllerAccess::class;

    private const TOP_WINDOWS = ['day' => 1, 'week' => 7, 'month' => 30];

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet) {
            $response->statusCode = 405;
            $response->headers->set('Allow', 'GET');
            return ['error' => 'method'];
        }

        $member = Yii::$app->user->identity;
        if ($member === null) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }
        $before = $request->get('before');
        $sort = $request->get('sort', 'new');
        $window = $request->get('window');
        if (array_diff(array_keys($request->getQueryParams()), ['r', 'before', 'sort', 'window'])
            || ($window !== null && ($sort !== 'top' || !is_string($window) || !isset(self::TOP_WINDOWS[$window])))
            || !in_array($sort, ['new', 'hot', 'top'], true) || ($sort !== 'new' && $before !== null)
            || ($before !== null && (!is_string($before) || !ctype_digit($before) || (int) $before < 1))) {
            $response->statusCode = 400;
            return ['error' => 'invalid-query'];
        }

        $query = DashboardStreamQuery::find(Post::class);
        $query->user = $member;
        $query->from = (int) $before;
        $ranked = $sort !== 'new';
        $query->limit = $ranked ? 80 : 21;
        $now = time();
        $posts = [];
        $last = null;
        $hasMore = false;
        $items = $sort === 'top' ? $this->topPosts($query, $now, self::TOP_WINDOWS[$window ?? 'week']) : $query->all();
        $participants = $sort === 'hot' ? $this->recentParticipants(array_column($items, 'id'), $member, $now) : [];
        foreach ($items as $item) {
            if ($item->state != Content::STATE_PUBLISHED) {
                continue;
            }
            if ($sort !== 'hot' && count($posts) === 20) {
                $hasMore = !$ranked;
                break;
            }
            $last = (int) $item->id;
            if (!$item->canView($member) || !ReadablePost::allowsAuthor($item->createdBy, $member)) {
                continue;
            }
            $post = $item->getPolymorphicRelation();
            $container = $item->container;
            if (!$post instanceof Post
                || ($container instanceof Space && (int) $container->visibility === Space::VISIBILITY_NONE
                    && !$container->isMember($member->id))) {
                continue;
            }
            $created = $ranked ? strtotime((string) $item->created_at . ' UTC') : false;
            $like = new LikeService($post, $member);
            $card = [
                'id' => $last,
                'reportReasons' => ReportsController::reasons($post),
                'reported' => ReportsController::received($post),
                ...PostVote::state($like, (int) $post->content->id, (int) $member->id),
                'saved' => SavedController::state((int) $member->id, (int) $post->content->id),
                'author' => $item->createdBy->displayName,
                'authorProfile' => PeopleController::authorProfile($item->createdBy, $member),
                'club' => $container instanceof Space ? $container->name : null,
                ...PostSpoiler::preview($post),
                'membersOnly' => ($container instanceof Space && (int) $container->visibility === Space::VISIBILITY_NONE)
                    || (int) $item->visibility === Content::VISIBILITY_PRIVATE,
                'url' => $item->getUrl(),
            ];
            if ($sort === 'hot') {
                $card['_rank'] = self::hotScore(
                    (int) $card['score'], $created === false ? 24.0 : ($now - $created) / 3600,
                    (int) ($participants[$last]['participants'] ?? 0),
                );
            }
            $posts[] = $card;
        }
        if ($sort === 'hot') {
            usort($posts, static fn($a, $b) => ($b['_rank'] <=> $a['_rank']) ?: ($b['id'] <=> $a['id']));
            $posts = array_map(static function ($post) {
                unset($post['_rank']);
                return $post;
            }, array_slice($posts, 0, 20));
        }
        return [
            'version' => 1,
            'posts' => $posts,
            'next' => $hasMore ? $last : null,
            'csrf' => $request->getCsrfToken(),
            'moderationUrl' => ReportsController::enabled() && $member->isSystemAdmin()
                ? Url::to(['/reportcontent/admin']) : null,
        ];
    }

    private function topPosts(DashboardStreamQuery $stream, int $now, int $days): iterable
    {
        $score = new Expression('
            (SELECT COUNT(*) FROM {{%like}} positive
             WHERE positive.content_id = content.id AND positive.content_addon_record_id IS NULL)
            - (SELECT COUNT(*) FROM {{%inkframe_post_downvote}} negative
               WHERE negative.content_id = content.id AND NOT EXISTS (
                   SELECT 1 FROM {{%like}} matching
                   WHERE matching.content_id = negative.content_id
                     AND matching.created_by = negative.user_id
                     AND matching.content_addon_record_id IS NULL
               ))
        ');
        $query = $stream->query(true)
            ->andWhere(['between', 'content.created_at', gmdate('Y-m-d H:i:s', $now - $days * 86400), gmdate('Y-m-d H:i:s', $now)])
            ->orderBy(new Expression('(' . $score->expression . ') DESC'))
            ->addOrderBy(['content.created_at' => SORT_DESC, 'content.id' => SORT_DESC]);
        $batchSize = 32;
        for ($offset = 0; ; $offset += $batchSize) {
            $batch = $query->limit($batchSize)->offset($offset)->all();
            yield from $batch;
            if (count($batch) < $batchSize) {
                return;
            }
        }
    }

    private function recentParticipants(array $postIds, User $viewer, int $now): array
    {
        $blockedBy = (new Query())->select('contentcontainer_id')
            ->from('{{%contentcontainer_blocked_users}}')->where(['user_id' => $viewer->id]);

        return Comment::find()->alias('reply')->asArray()
            ->select(['reply.content_id', 'participants' => new Expression('COUNT(DISTINCT reply.created_by)')])
            ->innerJoin(['post' => Content::tableName()], 'post.id = reply.content_id')
            ->innerJoin(['author' => User::tableName()], 'author.id = reply.created_by')
            ->where(['reply.content_id' => $postIds, 'reply.parent_comment_id' => null,
                'author.status' => User::STATUS_ENABLED])
            ->andWhere(['between', 'reply.created_at', gmdate('Y-m-d H:i:s', $now - 2 * 86400), gmdate('Y-m-d H:i:s', $now)])
            ->andWhere('reply.created_by <> post.created_by')
            ->andWhere(['not in', 'author.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'author.contentcontainer_id', $blockedBy])
            ->groupBy('reply.content_id')->indexBy('content_id')->all();
    }

    private static function hotScore(int $score, float $ageHours, int $participants): float
    {
        $support = 1 + log1p(abs($score));
        $discussion = 1 + .08 * min(5, $participants);
        return $discussion * ($score < 0 ? 1 / $support : $support) / (1 + max(0, $ageHours) / 24);
    }
}
