<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\user\models\User;
use Yii;
use yii\web\Response;

class BlocksController extends Controller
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
        if (!$viewer->allowBlockUsers()) {
            return $this->fail(403, 'disabled');
        }

        if ($request->isGet) {
            $after = $request->get('after');
            if ($after !== null && (!is_string($after) || !ctype_digit($after) || (int) $after < 1)) {
                return $this->fail(400, 'invalid-cursor');
            }
            $query = User::find()->andWhere(['user.id' => $viewer->getBlockedUserIds()])
                ->orderBy(['user.id' => SORT_ASC])->limit(26);
            if ($after !== null) {
                $query->andWhere(['>', 'user.id', (int) $after]);
            }
            $blocked = [];
            $next = null;
            foreach ($query->all() as $index => $person) {
                if ($index === 25) {
                    $next = $blocked[24]['id'];
                    break;
                }
                $blocked[] = ['id' => (int) $person->id, 'name' => $person->displayName];
            }
            return ['version' => 1, 'people' => $blocked, 'next' => $next, 'csrf' => $request->getCsrfToken()];
        }

        $id = $request->post('id');
        $blocked = $request->post('blocked');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1 || !in_array($blocked, ['0', '1'], true)) {
            return $this->fail(400, 'invalid-block');
        }
        if ((int) $id === (int) $viewer->id) {
            return $this->fail(403, 'self');
        }

        $lock = 'inkframe.blocks.' . $viewer->id;
        if (!Yii::$app->mutex->acquire($lock, 5)) {
            return $this->fail(503, 'retry');
        }
        try {
            $wasBlocked = in_array((int) $id, $viewer->getBlockedUserIds());
            if (!$wasBlocked && $blocked === '0') {
                return ['version' => 1, 'blocked' => false];
            }
            $query = User::find()->andWhere(['user.id' => (int) $id]);
            if (!$wasBlocked && $blocked === '1') {
                $query->available()->andWhere(['!=', 'user.visibility', User::VISIBILITY_HIDDEN]);
            }
            $target = $query->one();
            if ($target === null || (!$wasBlocked && $blocked === '1' && $target->isBlockedForUser($viewer))) {
                return $this->fail(404, 'not-found');
            }
            $result = Yii::$app->db->transaction(function () use ($blocked, $target, $viewer) {
                if ($blocked === '0') {
                    return $target->unblockForUser($viewer);
                }
                if (!$target->blockForUser($viewer)) {
                    return false;
                }
                if ($target->isFollowedByUser($viewer)) {
                    $target->unfollow($viewer);
                }
                if ($viewer->isFollowedByUser($target)) {
                    $viewer->unfollow($target);
                }
                return true;
            });
            if (!$result) {
                return $this->fail(422, 'block-failed');
            }
            return ['version' => 1, 'blocked' => $blocked === '1'];
        } finally {
            Yii::$app->mutex->release($lock);
        }
    }

    private function fail(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
