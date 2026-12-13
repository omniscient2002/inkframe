<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\like\services\LikeService;
use humhub\modules\comment\services\CommentListService;
use humhub\modules\content\models\Content;
use humhub\modules\user\models\User;
use yii\web\HttpException;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\content\widgets\richtext\converter\RichTextToPlainTextConverter;
use inkframe\community\services\ReadablePost;
use Yii;
use yii\db\Expression;
use yii\db\IntegrityException;
use yii\db\Query;
use yii\web\Response;

class DiscussionController extends Controller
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
        $member = Yii::$app->user->identity;
        if ($member === null) {
            return $this->fail(401, 'sign-in');
        }

        $id = $request->get('id');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1) {
            return $this->fail(400, 'invalid-post');
        }
        $post = ReadablePost::find((int) $id, $member);
        if ($post === null) {
            return $this->fail(404, 'not-found');
        }
        $parent = null;
        $parentId = $request->get('parent');
        if ($parentId !== null) {
            if (!is_string($parentId) || !ctype_digit($parentId) || (int) $parentId < 1) {
                return $this->fail(400, 'invalid-thread');
            }
            $parent = Comment::find()->where([
                'id' => (int) $parentId, 'content_id' => (int) $id, 'parent_comment_id' => null,
            ])->with('createdBy')->one();
            if ($parent === null || !ReadablePost::allowsAuthor($parent->createdBy, $member)) {
                return $this->fail(404, 'not-found');
            }
        }
        $canReply = Yii::$app->getModule('comment')->canComment($post->content);
        if ($request->isPost) {
            return $canReply ? $this->publishReply((int) $id, (int) $member->id, $parent?->id) : $this->fail(403, 'reply-forbidden');
        }

        $before = $request->get('before');
        $sort = $request->get('sort', 'new');
        $best = $sort === 'best';
        $beforeLikes = $request->get('beforeLikes');
        if (!in_array($sort, ['new', 'best'], true)
            || ($before !== null && (!is_string($before) || !ctype_digit($before) || (int) $before < 1))
            || (($best && $before !== null) !== ($beforeLikes !== null))
            || ($beforeLikes !== null && (!is_string($beforeLikes) || !ctype_digit($beforeLikes) || strlen($beforeLikes) > 9))) {
            return $this->fail(400, 'invalid-cursor');
        }
        $query = CommentListService::create($parent ?? $post)->getQuery()->orderBy(['id' => SORT_DESC])
            ->limit(21);
        if ($best) {
            $support = new Expression('(SELECT COUNT(DISTINCT reaction.created_by)
                FROM {{%like}} reaction INNER JOIN {{%record_map}} mapping ON mapping.id = reaction.content_addon_record_id
                WHERE mapping.model = :replyModel AND mapping.pk = comment.id
                    AND reaction.content_id = comment.content_id AND reaction.created_by <> comment.created_by)',
                [':replyModel' => Comment::class]);
            $query->addSelect(['reply_support' => $support])->orderBy(['reply_support' => SORT_DESC, 'id' => SORT_DESC]);
            if ($before !== null) {
                $query->andWhere(['or', ['<', $support, (int) $beforeLikes],
                    ['and', ['=', $support, (int) $beforeLikes], ['<', 'comment.id', (int) $before]]]);
            }
        } elseif ($before !== null) {
            $query->andWhere(['<', 'id', (int) $before]);
        }

        $comments = [];
        $last = null;
        $lastLikes = null;
        $hasMore = false;
        $batch = $query->asArray()->all();
        $records = Comment::find()->where(['id' => array_column(array_slice($batch, 0, 20), 'id')])
            ->with('createdBy')->indexBy('id')->all();
        foreach ($batch as $index => $row) {
            if ($index === 20) {
                $hasMore = true;
                break;
            }
            $last = (int) $row['id'];
            $lastLikes = $best ? (int) $row['reply_support'] : null;
            $comment = $records[$last] ?? null;
            if ($comment === null || !ReadablePost::allowsAuthor($comment->createdBy, $member)) {
                continue;
            }
            $comments[] = $this->replyData($post, $comment, $member);
        }
        return [
            'version' => 1,
            'post' => $parent === null && $before === null ? $this->postBody($post, $member) : null,
            'comments' => $comments,
            'parent' => $parent === null ? null : $this->replyData($post, $parent, $member),
            'next' => $hasMore ? $last : null,
            'nextLikes' => $hasMore ? $lastLikes : null,
            'watching' => $parent === null && $before === null ? $post->isFollowedByUser($member, true) : null,
            'watchCsrf' => $parent === null && $before === null ? $request->getCsrfToken() : null,
            'replyVoteCsrf' => $request->getCsrfToken(),
            'reportCsrf' => ReportsController::enabled() ? $request->getCsrfToken() : null,
            'csrf' => $canReply ? $request->getCsrfToken() : null,
        ];
    }

    public function actionAttachment(): Response
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->headers->set('Cache-Control', 'private, no-store');
        $response->headers->set('X-Content-Type-Options', 'nosniff');
        if (!$request->isGet) {
            $response->headers->set('Allow', 'GET');
            throw new HttpException(405);
        }
        $member = Yii::$app->user->identity;
        if ($member === null) {
            throw new HttpException(401);
        }
        $postId = $request->get('id');
        $fileId = $request->get('file');
        if (!is_string($postId) || !ctype_digit($postId) || (int) $postId < 1
            || !is_string($fileId) || !ctype_digit($fileId) || (int) $fileId < 1) {
            throw new HttpException(400);
        }
        $post = ReadablePost::find((int) $postId, $member);
        $file = $post?->fileManager->find()->andWhere(['id' => (int) $fileId])->one();
        if ($file === null || !$file->canView($member) || !$file->store->has()) {
            throw new HttpException(404);
        }
        $size = $file->store->fileSize();
        if ($size > 100 * 1024 * 1024) {
            throw new HttpException(413);
        }
        return $response->sendStreamAsFile($file->store->getContentStream(), $file->file_name, [
            'mimeType' => 'application/octet-stream',
            'fileSize' => $size,
        ]);
    }

    private function postBody(Post $post, User $member): array
    {
        $content = $post->content;
        $space = $content->container;
        $body = RichTextToPlainTextConverter::process($post->message);
        return [
            'title' => $post->title ?? '',
            'text' => mb_substr($body, 0, 16000),
            'truncated' => mb_strlen($body) > 16000,
            'attachments' => array_values(array_map(
                static fn($file) => ['id' => (int) $file->id, 'name' => $file->file_name],
                array_filter($post->fileManager->find()->orderBy(['id' => SORT_ASC])->limit(20)->all(),
                    static fn($file) => $file->canView($member))
            )),
            'membersOnly' => ($space instanceof Space && (int) $space->visibility === Space::VISIBILITY_NONE)
                || (int) $content->visibility !== Content::VISIBILITY_PUBLIC,
        ];
    }

    private function replyData(Post $post, Comment $comment, User $member): array
    {
        $like = new LikeService($comment, $member);
        return [
            'id' => (int) $comment->id,
            'canLike' => (int) $comment->created_by !== (int) $member->id && $like->canLike(),
            'liked' => $like->hasLiked(),
            'likes' => $like->getCount(),
            'author' => $comment->createdBy->displayName,
            'authorProfile' => PeopleController::authorProfile($comment->createdBy, $member),
            'reportReasons' => ReportsController::reasons($post, $comment),
            'reported' => ReportsController::received($post, $comment),
            'text' => mb_substr(RichTextToPlainTextConverter::process($comment->message), 0, 2000),
        ];
    }

    private function publishReply(int $contentId, int $memberId, ?int $parentId): array
    {
        $request = Yii::$app->request;
        $token = $request->post('requestId');
        $text = $request->post('text');
        if (!is_string($token) || !preg_match('/\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z/', $token)
            || !is_string($text) || trim($text) === '' || mb_strlen($text) > 2000) {
            return $this->fail(400, 'invalid-reply');
        }

        $key = ['user_id' => $memberId, 'request_id' => $token];
        $requestIdentity = $parentId === null ? ['reply', $contentId, $text] : ['thread-reply', $contentId, $parentId, $text];
        $fingerprint = hash('sha256', json_encode($requestIdentity, JSON_THROW_ON_ERROR));
        try {
            return Yii::$app->db->transaction(function ($db) use ($key, $fingerprint, $contentId, $parentId, $text) {
                $db->createCommand()->insert('{{%inkframe_post_request}}', $key + ['fingerprint' => $fingerprint])->execute();
                $comment = new Comment();
                if ($parentId !== null && $db->createCommand(
                    'SELECT id FROM {{%comment}} WHERE id = :id AND content_id = :post FOR UPDATE',
                    [':id' => $parentId, ':post' => $contentId]
                )->queryScalar() === false) {
                    throw new \DomainException('The parent reply was removed.');
                }
                $comment->content_id = $contentId;
                $comment->parent_comment_id = $parentId;
                $comment->message = preg_replace('/[\x21-\x2f\x3a-\x40\x5b-\x60\x7b-\x7e]/u', '\\\\$0', trim($text));
                if (!$comment->save()) {
                    throw new \DomainException('Could not save the reply.');
                }
                $db->createCommand()->update('{{%inkframe_post_request}}', [
                    'content_id' => $contentId,
                    'reply_id' => $comment->id,
                ], $key)->execute();
                Yii::$app->response->statusCode = 201;
                return ['version' => 1, 'id' => (int) $comment->id];
            });
        } catch (IntegrityException $error) {
            $receipt = (new Query())->from('{{%inkframe_post_request}}')->where($key)->one();
            if ($receipt === false) {
                throw $error;
            }
            if (!hash_equals($receipt['fingerprint'], $fingerprint)) {
                return $this->fail(409, 'request-already-used');
            }
            return ['version' => 1, 'id' => (int) $receipt['reply_id']];
        } catch (\DomainException) {
            return $this->fail(422, 'could-not-reply');
        }
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
