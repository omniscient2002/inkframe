<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use Yii;
use yii\db\Query;
use yii\web\Response;

/**
 * Canonical cross-device reading progress sync controller for InkFrame Android/iOS,
 * KOReader (KoSync partial-MD5 document hashes), and Stock Kobo e-readers.
 */
class SyncController extends Controller
{
    protected $access = ControllerAccess::class;

    public function actionProgress(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');

        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            $response->statusCode = 401;
            return ['error' => 'sign-in'];
        }

        if ($request->isPost) {
            $document = trim((string) $request->post('document', ''));
            $title = mb_substr(trim((string) $request->post('title', $document)), 0, 200);
            $percentage = (float) $request->post('percentage', 0);
            $locator = mb_substr((string) $request->post('locator', ''), 0, 255);
            $device = mb_substr(trim((string) $request->post('device', 'InkFrame')), 0, 100);
            if ($document === '' || strlen($document) > 128 || $percentage < 0.0 || $percentage > 1.0) {
                $response->statusCode = 400;
                return ['error' => 'invalid-progress'];
            }
            $now = time();
            Yii::$app->db->createCommand()->upsert('{{%inkframe_reading_progress}}', [
                'user_id' => (int) $viewer->id,
                'document_hash' => $document,
                'title' => $title,
                'percentage' => $percentage,
                'locator' => $locator,
                'device' => $device,
                'updated_at' => $now,
            ])->execute();
            return [
                'version' => 1,
                'record' => [
                    'document' => $document,
                    'title' => $title,
                    'percentage' => $percentage,
                    'progress' => $locator,
                    'device' => $device,
                    'timestamp' => $now,
                ],
            ];
        }

        $doc = $request->get('document');
        $query = (new Query())
            ->select(['document' => 'document_hash', 'title', 'percentage', 'progress' => 'locator', 'device', 'timestamp' => 'updated_at'])
            ->from('{{%inkframe_reading_progress}}')
            ->where(['user_id' => (int) $viewer->id])
            ->orderBy(['updated_at' => SORT_DESC]);

        if (is_string($doc) && $doc !== '') {
            return ['version' => 1, 'record' => $query->andWhere(['document_hash' => $doc])->one() ?: null];
        }

        return [
            'version' => 1,
            'records' => $query->limit(100)->all(),
            'kosyncPath' => '/syncs/progress',
        ];
    }
}
