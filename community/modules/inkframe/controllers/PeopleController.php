<?php

namespace inkframe\community\controllers;

use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\space\models\Space;
use humhub\modules\content\models\Content;
use humhub\modules\like\services\LikeService;
use humhub\modules\content\widgets\richtext\converter\RichTextToPlainTextConverter;
use inkframe\community\services\DiscoveryRanking;
use inkframe\community\services\PostVote;
use inkframe\community\services\DiscussionCard;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\PostSpoiler;
use humhub\modules\post\models\Post;
use humhub\modules\user\permissions\ViewAboutPage;
use humhub\components\access\ControllerAccess;
use humhub\modules\user\components\PeopleQuery;
use humhub\modules\user\models\User;
use humhub\modules\user\permissions\PeopleAccess;
use Yii;
use yii\web\Response;
use yii\db\Query;

class PeopleController extends Controller
{
    protected $access = ControllerAccess::class;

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
        if (!Yii::$app->user->permissionManager->can(new PeopleAccess())) {
            return $this->fail(403, 'forbidden');
        }
        $followEnabled = !Yii::$app->getModule('user')->disableFollow;
        if ($request->isPost) {
            $id = $request->post('id');
            $follow = $request->post('follow');
            if (!is_string($id) || !ctype_digit($id) || (int) $id < 1 || !in_array($follow, ['0', '1'], true)) {
                return $this->fail(400, 'invalid-follow');
            }
            $person = User::find()->available()->andWhere(['user.id' => (int) $id])
                ->andWhere(['!=', 'user.visibility', User::VISIBILITY_HIDDEN])->one();
            if ($person === null || $viewer->isBlockedForUser($person) || $person->isBlockedForUser($viewer)) {
                return $this->fail(404, 'not-found');
            }
            if ((int) $person->id === (int) $viewer->id || ($follow === '1' && !$followEnabled)) {
                return $this->fail(403, 'forbidden');
            }
            $following = $person->isFollowedByUser($viewer);
            if ($follow === '1' && !$following) {
                $person->follow($viewer);
            } elseif ($follow === '0' && $following) {
                $person->unfollow($viewer);
            }
            return ['version' => 1, 'following' => $person->isFollowedByUser($viewer)];
        }

        $keyword = $request->get('keyword', '');
        $page = $request->get('page', '1');
        if (array_diff(array_keys($request->getQueryParams()), ['r', 'keyword', 'page'])
            || !is_string($keyword) || mb_strlen($keyword) > 100
            || !is_string($page) || !ctype_digit($page) || (int) $page < 1 || (int) $page > 400) {
            return $this->fail(400, 'invalid-query');
        }

        $query = (new PeopleQuery());
        if ($keyword === '') {
            $query->addOrderBy(['user.last_login' => SORT_DESC, 'user.id' => SORT_ASC]);
        } else {
            $query->addOrderBy(['user.id' => SORT_ASC]);
        }
        $viewerClubIds = (new Query())->select('space_id')->from('space_membership')
            ->where(['user_id' => $viewer->id, 'status' => \humhub\modules\space\models\Membership::STATUS_MEMBER])
            ->column();
        $people = [];
        if ((int) $page <= $query->pagination->getPageCount()) {
            foreach ($query->all() as $person) {
                if ($viewer->isBlockedForUser($person) || $person->isBlockedForUser($viewer)) {
                    continue;
                }
                $following = $person->isFollowedByUser($viewer);
                $mutualClubs = 0;
                if ((int) $person->id !== (int) $viewer->id && $viewerClubIds !== []) {
                    $mutualClubs = (int) (new Query())->from('space_membership')
                        ->where(['user_id' => $person->id, 'space_id' => $viewerClubIds,
                            'status' => \humhub\modules\space\models\Membership::STATUS_MEMBER])->count();
                }
                $people[] = [
                    'id' => (int) $person->id,
                    'name' => $person->displayName,
                    'url' => $person->getUrl(),
                    'following' => $following,
                    'mutualClubs' => $mutualClubs,
                    'canBlock' => (int) $person->id !== (int) $viewer->id && $viewer->allowBlockUsers(),
                    'canFollow' => (int) $person->id !== (int) $viewer->id && ($followEnabled || $following),
                ];
            }
        }
        return [
            'version' => 1,
            'people' => $people,
            'next' => (int) $page < min(400, $query->pagination->getPageCount()) ? (int) $page + 1 : null,
            'csrf' => $request->getCsrfToken(),
            'blocksEnabled' => $viewer->allowBlockUsers(),
        ];
    }

    public static function authorProfile(User $author, User $viewer): ?array
    {
        if (!$author->isVisible() || !Yii::$app->user->permissionManager->can(new PeopleAccess())
            || $viewer->isBlockedForUser($author) || $author->isBlockedForUser($viewer)) {
            return null;
        }
        return ['id' => (int) $author->id, 'url' => $author->getUrl()];
    }

    public function actionProfile(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet) {
            $response->headers->set('Allow', 'GET');
            return $this->fail(405, 'method');
        }
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            return $this->fail(401, 'sign-in');
        }
        if (!Yii::$app->user->permissionManager->can(new PeopleAccess())) {
            return $this->fail(403, 'forbidden');
        }
        $id = $request->get('id');
        $view = $request->get('view', 'posts');
        if (!in_array($view, ['posts', 'replies'], true)) {
            return $this->fail(400, 'invalid-profile-view');
        }
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1) {
            return $this->fail(400, 'invalid-person');
        }
        $person = User::find()->available()->andWhere(['user.id' => (int) $id])->one();
        if ($person === null || !$person->isVisible()
            || $viewer->isBlockedForUser($person) || $person->isBlockedForUser($viewer)) {
            return $this->fail(404, 'not-found');
        }
        $bio = '';
        if ($person->profile !== null && $person->getPermissionManager($viewer)->can(new ViewAboutPage())) {
            foreach ($person->profile->getProfileFields() as $field) {
                if ($field->internal_name === 'about') {
                    $bio = mb_substr(RichTextToPlainTextConverter::process($field->getUserValue($person, true, false)), 0, 1200);
                    break;
                }
            }
        }
        $posts = [];
        $module = Yii::$app->getModule('user');
        if ($view === 'posts' && !$module->profileDisableStream && $person->contentcontainer_id) {
            $recent = Post::find()->readable()->andWhere([
                'content.contentcontainer_id' => $person->contentcontainer_id,
                'content.created_by' => $person->id,
                'content.state' => Content::STATE_PUBLISHED,
            ])->orderBy(['content.id' => SORT_DESC])->limit(10)->all();
            foreach ($recent as $post) {
                $content = $post->content;
                if (!$content->canView($viewer)) {
                    continue;
                }
                $like = new LikeService($post, $viewer);
                $posts[] = [
                    'id' => (int) $content->id,
                    'author' => $person->displayName,
                    'club' => null,
                    ...PostSpoiler::preview($post),
                    'membersOnly' => (int) $content->visibility !== Content::VISIBILITY_PUBLIC,
                    'url' => $content->getUrl(),
                    ...PostVote::state($like, (int) $post->content->id, (int) $viewer->id),
                    'saved' => SavedController::state((int) $viewer->id, (int) $post->content->id),
                    'reportReasons' => ReportsController::reasons($post),
                    'reported' => ReportsController::received($post),
                ];
            }
        }
        $self = (int) $person->id === (int) $viewer->id;
        $following = $person->isFollowedByUser($viewer);
        $followersCount = (int) (new Query())->from('user_follow')
            ->where(['object_model' => User::class, 'object_id' => $person->id])->count();
        $followingCount = (int) (new Query())->from('user_follow')
            ->where(['user_id' => $person->id, 'object_model' => User::class])->count();
        $personClubIds = (new Query())->select('m.space_id')->from(['m' => 'space_membership'])
            ->innerJoin(['s' => Space::tableName()], 's.id = m.space_id')
            ->where(['m.user_id' => $person->id, 'm.status' => \humhub\modules\space\models\Membership::STATUS_MEMBER,
                's.status' => Space::STATUS_ENABLED])
            ->andWhere(['!=', 's.visibility', Space::VISIBILITY_NONE])->column();
        $clubsCount = count($personClubIds);
        $mutualClubsCount = 0;
        if (!$self && $personClubIds !== []) {
            $mutualClubsCount = (int) (new Query())->from('space_membership')
                ->where(['user_id' => $viewer->id, 'space_id' => $personClubIds,
                    'status' => \humhub\modules\space\models\Membership::STATUS_MEMBER])->count();
        }
        $sharedInterests = [];
        $sharesInterests = $self || (bool) (new Query())->select('share_interests')
            ->from('{{%inkframe_discovery_preference}}')->where(['user_id' => $person->id])->scalar();
        if ($sharesInterests) {
            $topicKeys = (new Query())->select('topic')->from('{{%inkframe_interest}}')
                ->where(['user_id' => $person->id])->orderBy('topic')->column();
            foreach ($topicKeys as $key) {
                if (isset(DiscoveryRanking::TOPICS[$key])) {
                    $sharedInterests[] = DiscoveryRanking::TOPICS[$key];
                }
            }
        }
        return [
            'version' => 1,
            'name' => $person->displayName,
            'bio' => $bio,
            'followersCount' => $followersCount,
            'followingCount' => $followingCount,
            'clubsCount' => $clubsCount,
            'mutualClubsCount' => $mutualClubsCount,
            'interests' => $sharedInterests,
            'following' => $following,
            'canFollow' => !$self && (!$module->disableFollow || $following),
            'canBlock' => !$self && $viewer->allowBlockUsers(),
            'csrf' => $request->getCsrfToken(),
            'posts' => $posts,
            'canBrowseReplies' => !$module->profileDisableStream,
            'replies' => $view === 'replies' && !$module->profileDisableStream ? $this->publicReplies($person, $viewer) : [],
        ];
    }

    private function publicReplies(User $person, User $viewer): array
    {
        $replies = [];
        $query = Comment::find()->alias('reply')
            ->innerJoin(['parent_post' => Content::tableName()], 'parent_post.id = reply.content_id')
            ->where(['reply.created_by' => $person->id, 'parent_post.object_model' => Post::class,
                'parent_post.visibility' => Content::VISIBILITY_PUBLIC, 'parent_post.state' => Content::STATE_PUBLISHED])
            ->andWhere(['not exists', (new Query())->from(['spoiler' => PostSpoiler::TABLE])
                ->where('spoiler.content_id = reply.content_id')])
            ->orderBy(['reply.id' => SORT_DESC])->limit(40);
        foreach ($query->all() as $reply) {
            $post = ReadablePost::find((int) $reply->content_id, $viewer);
            if ($post === null || (int) $post->content->visibility !== Content::VISIBILITY_PUBLIC) {
                continue;
            }
            $container = $post->content->container;
            if (!($container instanceof Space && (int) $container->visibility === Space::VISIBILITY_ALL
                    && (int) $container->status === Space::STATUS_ENABLED)
                && !($container instanceof User && (int) $container->visibility === User::VISIBILITY_ALL)) {
                continue;
            }
            $root = $reply->parent_comment_id === null ? $reply : Comment::findOne([
                'id' => (int) $reply->parent_comment_id, 'content_id' => (int) $reply->content_id, 'parent_comment_id' => null,
            ]);
            if ($root === null || !ReadablePost::allowsAuthor($root->createdBy, $viewer)) {
                continue;
            }
            $card = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, (int) $reply->content_id));
            if ($card['spoiler']) {
                continue;
            }
            $replies[] = [
                'id' => (int) $reply->id, 'parent' => (int) $root->id,
                'text' => mb_substr(RichTextToPlainTextConverter::process($reply->message), 0, 400),
                'post' => $card,
            ];
            if (count($replies) === 10) {
                break;
            }
        }
        return $replies;
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
