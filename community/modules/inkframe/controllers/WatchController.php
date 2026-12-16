<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use inkframe\community\services\ReadablePost;
use Yii;
use yii\web\Response;

class WatchController extends Controller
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
        $watch = $request->post('watch');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1 || (int) $id > 2147483647
            || !in_array($watch, ['0', '1'], true)) {
            $response->statusCode = 400;
            return ['error' => 'invalid-watch'];
        }
        $post = ReadablePost::find((int) $id, $member);
        if ($post === null) {
            $response->statusCode = 404;
            return ['error' => 'not-found'];
        }

        $desired = $watch === '1';
        if ($post->isFollowedByUser($member, true) !== $desired && !$post->follow($member, $desired)) {
            $response->statusCode = 503;
            return ['error' => 'retry'];
        }
        return ['version' => 1, 'watching' => $post->isFollowedByUser($member, true)];
    }
}
