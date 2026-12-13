<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\post\models\Post;
use humhub\modules\reportcontent\helpers\Permission;
use humhub\modules\reportcontent\models\ReportContent;
use inkframe\community\services\ReadablePost;
use Yii;
use yii\web\Response;

class ReportsController extends Controller
{
    protected $access = ControllerAccess::class;

    public static function enabled(): bool
    {
        return Yii::$app->getModule('reportcontent') !== null;
    }

    public static function reasons(Post $post, ?Comment $comment = null): array
    {
        if (!self::enabled() || !($comment === null ? Permission::canReportContent($post) : Permission::canReportComment($comment))) {
            return [];
        }
        $report = new ReportContent(['content_id' => $post->content->id, 'comment_id' => $comment?->id]);
        $items = [];
        foreach ($report->getReasons(true) as $id => $label) {
            $items[] = ['id' => $id, 'label' => $label];
        }
        return $items;
    }

    public static function received(Post $post, ?Comment $comment = null): bool
    {
        return self::enabled() && ReportContent::find()->andWhere([
            'content_id' => $post->content->id,
            'comment_id' => $comment?->id,
            'created_by' => Yii::$app->user->id,
        ])->exists();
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
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            return $this->fail(401, 'sign-in');
        }
        if (!self::enabled()) {
            return $this->fail(404, 'not-found');
        }

        $id = $request->post('id');
        $reason = $request->post('reason');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || !is_string($reason) || !ctype_digit($reason)) {
            return $this->fail(400, 'invalid-report');
        }
        $post = ReadablePost::find((int) $id, $viewer);
        if ($post === null) {
            return $this->fail(404, 'not-found');
        }
        $comment = null;
        $commentId = $request->post('comment');
        if ($commentId !== null) {
            if (!is_string($commentId) || !ctype_digit($commentId) || (int) $commentId < 1) {
                return $this->fail(400, 'invalid-report');
            }
            $comment = Comment::findOne(['id' => (int) $commentId, 'content_id' => (int) $id]);
            if ($comment === null || !ReadablePost::allowsAuthor($comment->createdBy, $viewer)
                || ($comment->parent_comment_id !== null
                    && !ReadablePost::allowsAuthor($comment->parentComment?->createdBy, $viewer))) {
                return $this->fail(404, 'not-found');
            }
        }
        $reasons = array_column(self::reasons($post, $comment), 'id');
        if (!in_array((int) $reason, $reasons, true)) {
            return $this->fail(403, 'reason-forbidden');
        }

        $lock = 'inkframe.report.' . $viewer->id . '.' . $post->content->id . '.' . ($comment?->id ?? 0);
        if (!Yii::$app->mutex->acquire($lock, 5)) {
            return $this->fail(503, 'retry');
        }
        try {
            $target = ['content_id' => $post->content->id, 'comment_id' => $comment?->id, 'created_by' => $viewer->id];
            $report = ReportContent::findOne($target);
            if ($report === null) {
                $report = new ReportContent($target + ['reason' => (int) $reason]);
                if (!$report->save()) {
                    return $this->fail(422, 'report-failed');
                }
            }
            return ['version' => 1, 'received' => true];
        } finally {
            Yii::$app->mutex->release($lock);
        }
    }

    private function fail(int $code, string $error): array
    {
        Yii::$app->response->statusCode = $code;
        return ['error' => $error];
    }
}
