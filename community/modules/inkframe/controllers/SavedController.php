<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use inkframe\community\services\DiscussionCard;
use inkframe\community\services\ReadablePost;
use Yii;
use yii\db\Query;
use yii\web\Response;

class SavedController extends Controller
{
    protected $access = ControllerAccess::class;
    private const TABLE = '{{%inkframe_saved_post}}';

    public static function state(int $userId, int $contentId): bool
    {
        return (new Query())->from(self::TABLE)->where(['user_id' => $userId, 'content_id' => $contentId])->exists();
    }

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
        if ($request->isPost) {
            $id = $request->post('id');
            $saved = $request->post('saved');
            if (!$this->validId($id) || !in_array($saved, ['0', '1'], true)) {
                return $this->fail(400, 'invalid-save');
            }
            $key = ['user_id' => (int) $viewer->id, 'content_id' => (int) $id];
            $command = Yii::$app->db->createCommand();
            if ($saved === '1') {
                if (ReadablePost::find((int) $id, $viewer) === null) {
                    return $this->fail(404, 'not-found');
                }
                $command->upsert(self::TABLE, $key, false)->execute();
            } else {
                $command->delete(self::TABLE, $key)->execute();
            }
            return ['version' => 1, 'saved' => $saved === '1'];
        }

        $before = $request->get('before');
        if ($before !== null && !$this->validId($before)) {
            return $this->fail(400, 'invalid-cursor');
        }
        $query = (new Query())->from(self::TABLE)->where(['user_id' => $viewer->id])
            ->orderBy(['id' => SORT_DESC])->limit(21);
        if ($before !== null) {
            $query->andWhere(['<', 'id', (int) $before]);
        }
        $posts = [];
        $last = $next = null;
        foreach ($query->all() as $index => $row) {
            if ($index === 20) {
                $next = $last;
                break;
            }
            $last = (int) $row['id'];
            $post = ReadablePost::find((int) $row['content_id'], $viewer);
            if ($post === null) {
                continue;
            }
            $posts[] = DiscussionCard::fromPost($post, $viewer, true);
        }
        return ['version' => 1, 'posts' => $posts, 'next' => $next, 'csrf' => $request->getCsrfToken()];
    }

    private function validId($value): bool
    {
        return is_string($value) && ctype_digit($value) && (int) $value > 0 && (int) $value <= 2147483647;
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
