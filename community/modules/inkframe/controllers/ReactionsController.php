<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\like\services\LikeService;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\PostVote;
use Yii;
use yii\web\Response;

class ReactionsController extends Controller
{
    protected $access = ControllerAccess::class;

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');

        if (!$request->isPost) {
            $response->statusCode = 405;
            $response->headers->set('Allow', 'POST');
            return ['error' => 'method'];
        }
        $member = Yii::$app->user->identity;
        if ($member === null) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }
        $id = $request->post('id');
        $liked = $request->post('liked');
        $vote = $request->post('vote');
        $replyId = $request->post('reply');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || ($replyId !== null && (!is_string($replyId) || !ctype_digit($replyId)
                || (int) $replyId < 1 || (int) $replyId > 2147483647 || $vote !== null))
            || ($vote === null ? !in_array($liked, ['0', '1'], true)
                : ($liked !== null || !in_array($vote, ['-1', '0', '1'], true)))) {
            $response->statusCode = 400;
            return ['error' => 'invalid-reaction'];
        }

        $post = ReadablePost::find((int) $id, $member);
        if ($post === null) {
            $response->statusCode = 404;
            return ['error' => 'not-found'];
        }

        if ($replyId !== null) {
            $reply = Comment::findOne(['id' => (int) $replyId, 'content_id' => (int) $id]);
            $root = $reply?->parent_comment_id === null ? $reply : Comment::findOne([
                'id' => (int) $reply->parent_comment_id, 'content_id' => (int) $id, 'parent_comment_id' => null,
            ]);
            if ($reply === null || $root === null || !ReadablePost::allowsAuthor($reply->createdBy, $member)
                || !ReadablePost::allowsAuthor($root->createdBy, $member)) {
                $response->statusCode = 404;
                return ['error' => 'not-found'];
            }

            $like = new LikeService($reply, $member);
            if ((int) $reply->created_by === (int) $member->id || !$like->canLike()) {
                $response->statusCode = 403;
                return ['error' => 'forbidden'];
            }
            $desired = $liked === '1';
            if ($desired !== $like->hasLiked()) {
                $desired ? $like->like() : $like->unlike();
            }
            $state = new LikeService($reply, $member);
            return ['version' => 1, 'liked' => $state->hasLiked(), 'likes' => $state->getCount()];
        }

        $like = new LikeService($post, $member);
        if (!$like->canLike()) {
            $response->statusCode = 403;
            return ['error' => 'forbidden'];
        }
        $lock = "inkframe.vote.{$member->id}." . (int) $id;
        if (!Yii::$app->mutex->acquire($lock, 5)) {
            $response->statusCode = 503;
            return ['error' => 'retry'];
        }
        try {
            Yii::$app->db->transaction(function ($db) use ($id, $member, $like, $vote, $liked) {
                $key = ['content_id' => (int) $id, 'user_id' => (int) $member->id];
                $up = $vote === '1' || $liked === '1';
                if ($up && !$like->hasLiked() && !$like->like()) {
                    throw new \RuntimeException('Could not store the upvote.');
                }
                if (!$up && $like->hasLiked() && !$like->unlike()) {
                    throw new \RuntimeException('Could not remove the upvote.');
                }
                if ($vote === '-1') {
                    $db->createCommand()->upsert(PostVote::TABLE, $key, false)->execute();
                } elseif ($up || $vote === '0') {
                    $db->createCommand()->delete(PostVote::TABLE, $key)->execute();
                }
            });
            return ['version' => 1] + PostVote::state($like, (int) $id, (int) $member->id);
        } finally {
            Yii::$app->mutex->release($lock);
        }
    }
}
