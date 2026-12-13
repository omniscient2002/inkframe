<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\content\models\Content;
use humhub\modules\content\widgets\richtext\converter\RichTextToPlainTextConverter;
use humhub\modules\post\models\Post;
use humhub\modules\topic\models\Topic;
use humhub\modules\user\models\Profile;
use humhub\modules\user\models\User;
use inkframe\community\services\DiscussionCard;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\PostSpoiler;
use Yii;
use yii\db\Expression;
use yii\db\Query;
use yii\web\Response;

class SearchController extends Controller
{
    protected $access = ControllerAccess::class;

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
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }
        $keyword = $request->get('q', '');
        $topicId = $request->get('topic');
        $page = $request->get('page', '1');
        $view = $request->get('view', 'posts');
        if (!in_array($view, ['posts', 'replies'], true) || !is_string($keyword) || strlen($keyword) > 400 || !mb_check_encoding($keyword, 'UTF-8')
            || (mb_strlen(trim($keyword)) < 2 && ($topicId === null || trim($keyword) !== ''))
            || mb_strlen(trim($keyword)) > 100
            || ($topicId !== null && (!is_string($topicId) || !ctype_digit($topicId)
                || (int) $topicId < 1 || (int) $topicId > 2147483647))
            || !is_string($page) || !ctype_digit($page) || (int) $page < 1 || (int) $page > 10) {
            $response->statusCode = 400;
            return ['error' => 'invalid-search'];
        }
        $keyword = trim($keyword);
        // Literal substring matching also treats SQL wildcard characters as ordinary search text.
        $rank = new Expression('CASE
            WHEN post.title = :searchExact THEN 0
            WHEN LOCATE(:searchPrefix, post.title) = 1 THEN 1
            WHEN LOCATE(:searchTitle, post.title) > 0 THEN 2
            WHEN LOCATE(:searchAuthor, CONCAT_WS(\' \', profile_search.firstname, profile_search.lastname)) > 0
                OR LOCATE(:searchUsername, author_search.username) > 0 THEN 3
            ELSE 4 END', [
                ':searchExact' => $keyword, ':searchPrefix' => $keyword, ':searchTitle' => $keyword,
                ':searchAuthor' => $keyword, ':searchUsername' => $keyword,
            ]);
        $query = Post::find()->readable()
            ->innerJoin(['author_search' => User::tableName()], 'author_search.id = content.created_by')
            ->andWhere(['not exists', (new Query())->from(['spoiler' => PostSpoiler::TABLE])
                ->where('spoiler.content_id = content.id')])
            ->andWhere(['content.state' => Content::STATE_PUBLISHED, 'author_search.status' => User::STATUS_ENABLED]);
        if ($topicId !== null) {
            $topic = (new Query())->from(['relation' => '{{%content_tag_relation}}'])
                ->innerJoin(['label' => Topic::tableName()], 'label.id = relation.tag_id')
                ->where(['label.id' => (int) $topicId, 'label.type' => Topic::class])
                ->andWhere('relation.content_id = content.id')
                ->andWhere(['or', ['label.contentcontainer_id' => null], 'label.contentcontainer_id = content.contentcontainer_id']);
            $query->andWhere(['exists', $topic]);
        }
        if ($view === 'replies') {
            return $this->replyResults($query->select('content.id')->orderBy([]), $viewer, $keyword, (int) $page);
        }
        if ($keyword !== '') {
            $query->leftJoin(['profile_search' => Profile::tableName()], 'profile_search.user_id = author_search.id')
            ->andWhere(['or', ['like', 'post.title', $keyword], ['like', 'post.message', $keyword],
                ['like', 'author_search.username', $keyword],
                ['like', new Expression("CONCAT_WS(' ', profile_search.firstname, profile_search.lastname)"), $keyword]])
                ->orderBy($rank);
        } else {
            $query->orderBy([]);
        }
        $query->addOrderBy(['content.id' => SORT_DESC])->limit(21)->offset(((int) $page - 1) * 20);
        $results = [];
        $next = null;
        foreach ($query->all() as $index => $candidate) {
            if ($index === 20) {
                $next = (int) $page < 10 ? (int) $page + 1 : null;
                break;
            }
            $contentId = (int) $candidate->content->id;
            $post = ReadablePost::find($contentId, $viewer);
            if ($post !== null) {
                $results[] = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, $contentId));
            }
        }
        return ['version' => 1, 'posts' => $results, 'next' => $next, 'csrf' => $request->getCsrfToken()];
    }

    private function replyResults(Query $eligible, User $viewer, string $keyword, int $page): array
    {
        $query = Comment::find()->alias('reply')->with('createdBy')
            ->innerJoin(['reply_author' => User::tableName()], 'reply_author.id = reply.created_by')
            ->where(['reply.content_id' => $eligible, 'reply_author.status' => User::STATUS_ENABLED])
            ->andWhere(['not in', 'reply_author.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'reply_author.contentcontainer_id',
                (new Query())->select('contentcontainer_id')->from('{{%contentcontainer_blocked_users}}')
                    ->where(['user_id' => $viewer->id])]);
        if ($keyword !== '') {
            $query->andWhere(['like', 'reply.message', $keyword]);
        }
        $query->orderBy(['reply.id' => SORT_DESC])->limit(21)->offset(($page - 1) * 20);
        $results = [];
        $next = null;
        foreach ($query->all() as $index => $reply) {
            if ($index === 20) {
                $next = $page < 10 ? $page + 1 : null;
                break;
            }
            $contentId = (int) $reply->content_id;
            $post = ReadablePost::find($contentId, $viewer);
            if ($post === null || !ReadablePost::allowsAuthor($reply->createdBy, $viewer)) {
                continue;
            }
            $root = $reply->parent_comment_id === null ? $reply : Comment::findOne([
                'id' => (int) $reply->parent_comment_id, 'content_id' => $contentId, 'parent_comment_id' => null,
            ]);
            if ($root === null || !ReadablePost::allowsAuthor($root->createdBy, $viewer)) {
                continue;
            }
            $card = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, $contentId));
            if ($card['spoiler']) {
                continue;
            }
            $card['replyMatch'] = [
                'parent' => (int) $root->id,
                'author' => $reply->createdBy->displayName,
                'text' => mb_substr(RichTextToPlainTextConverter::process($reply->message), 0, 500),
            ];
            $results[] = $card;
        }
        return ['version' => 1, 'posts' => $results, 'next' => $next, 'csrf' => Yii::$app->request->getCsrfToken()];
    }
}
