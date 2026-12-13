<?php

namespace inkframe\community\controllers;

use humhub\components\Controller;
use humhub\components\access\ControllerAccess;
use humhub\modules\content\models\Content;
use humhub\modules\like\services\LikeService;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\space\components\SpaceDirectoryQuery;
use humhub\modules\space\permissions\SpaceDirectoryAccess;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\PostVote;
use inkframe\community\services\PostSpoiler;
use Yii;
use yii\web\Response;

class ClubsController extends Controller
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
        if (Yii::$app->user->isGuest) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }
        if (!Yii::$app->user->permissionManager->can(new SpaceDirectoryAccess())) {
            $response->statusCode = 403;
            return ['error' => 'forbidden'];
        }
        $keyword = $request->get('keyword', '');
        $page = $request->get('page', '1');
        if (array_diff(array_keys($request->getQueryParams()), ['r', 'keyword', 'page'])
            || !is_string($keyword) || mb_strlen($keyword) > 100 || !is_string($page)
            || !ctype_digit($page) || (int) $page < 1 || (int) $page > 400) {
            $response->statusCode = 400;
            return ['error' => 'invalid-query'];
        }

        // Use the same visibility, blocked-space and membership filtering as HumHub's web directory.
        $query = (new SpaceDirectoryQuery())->addOrderBy(['space.id' => SORT_ASC]);
        if ((int) $page > $query->pagination->getPageCount()) {
            return ['version' => 1, 'clubs' => [], 'next' => null];
        }
        $clubs = [];
        foreach ($query->all() as $space) {
            $clubs[] = [
                'id' => (int) $space->id,
                'name' => $space->name,
                'description' => $space->description ?? '',
                'member' => $space->isMember(Yii::$app->user->id),
                'inviteOnly' => (int) $space->join_policy === $space::JOIN_POLICY_NONE,
                'url' => $space->getUrl(),
            ];
        }
        return [
            'version' => 1,
            'clubs' => $clubs,
            'next' => (int) $page < min(400, $query->pagination->getPageCount()) ? (int) $page + 1 : null,
        ];
    }
    public function actionPosts(): array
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
        $id = $request->get('id');
        $before = $request->get('before');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || ($before !== null && (!is_string($before) || !ctype_digit($before) || (int) $before < 1))) {
            $response->statusCode = 400;
            return ['error' => 'invalid-query'];
        }

        $space = $this->visibleSpace((int) $id, (int) $member->id);
        if ($space === null) {
            $response->statusCode = 404;
            return ['error' => 'not-found'];
        }

        $query = Post::find()->contentContainer($space)->readable()
            ->andWhere(['content.state' => Content::STATE_PUBLISHED])
            ->orderBy(['content.id' => SORT_DESC])->limit(21);
        if ($before !== null) {
            $query->andWhere(['<', 'content.id', (int) $before]);
        }
        $posts = [];
        $last = null;
        $hasMore = false;
        foreach ($query->all() as $index => $post) {
            if ($index === 20) {
                $hasMore = true;
                break;
            }
            $last = (int) $post->content->id;
            if (!$post->content->canView($member) || !ReadablePost::allowsAuthor($post->content->createdBy, $member)) {
                continue;
            }
            $like = new LikeService($post, $member);
            $posts[] = [
                'id' => $last,
                'reportReasons' => ReportsController::reasons($post),
                'reported' => ReportsController::received($post),
                ...PostVote::state($like, (int) $post->content->id, (int) $member->id),
                'saved' => SavedController::state((int) $member->id, (int) $post->content->id),
                'author' => $post->content->createdBy->displayName,
                'authorProfile' => PeopleController::authorProfile($post->content->createdBy, $member),
                ...PostSpoiler::preview($post),
                'membersOnly' => (int) $space->visibility === Space::VISIBILITY_NONE
                    || (int) $post->content->visibility === Content::VISIBILITY_PRIVATE,
                'url' => $post->content->getUrl(),
            ];
        }
        return [
            'version' => 1,
            'posts' => $posts,
            'next' => $hasMore ? $last : null,
            'csrf' => $request->getCsrfToken(),
            'composer' => PublishingController::composer($space),
            'membership' => MembershipController::state($space),
            'canViewMembers' => $space->canViewMembers($member->id),
        ];
    }

    public function actionMembers(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet) {
            $response->headers->set('Allow', 'GET');
            $response->statusCode = 405;
            return ['error' => 'method'];
        }
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }
        $id = $request->get('id');
        $after = $request->get('after');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || ($after !== null && (!is_string($after) || !ctype_digit($after) || (int) $after < 1))) {
            $response->statusCode = 400;
            return ['error' => 'invalid-query'];
        }
        $space = $this->visibleSpace((int) $id, (int) $viewer->id);
        if ($space === null || !$space->canViewMembers($viewer->id)) {
            $response->statusCode = 404;
            return ['error' => 'not-found'];
        }
        $query = $space->getMemberListService()->getAvailableQuery($viewer)
            ->orderBy(['user.id' => SORT_ASC])->limit(26);
        if ($after !== null) {
            $query->andWhere(['>', 'user.id', (int) $after]);
        }

        $members = [];
        $last = null;
        $next = null;
        foreach ($query->all() as $index => $person) {
            if ($index === 25) {
                $next = $last;
                break;
            }
            $last = (int) $person->id;
            if (!$person->isVisible() || !ReadablePost::allowsAuthor($person, $viewer)) {
                continue;
            }
            $members[] = [
                'author' => $person->displayName,
                'authorProfile' => PeopleController::authorProfile($person, $viewer),
            ];
        }
        return ['version' => 1, 'members' => $members, 'next' => $next];
    }

    private function visibleSpace(int $id, int $viewerId): ?Space
    {
        $space = Space::find()->visible()->filterBlockedSpaces()->andWhere(['space.id' => $id])->one();
        return $space !== null
            && ((int) $space->visibility !== Space::VISIBILITY_NONE || $space->isMember($viewerId)) ? $space : null;
    }

}
