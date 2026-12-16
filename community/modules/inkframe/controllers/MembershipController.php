<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\admin\permissions\ManageSpaces;
use humhub\modules\space\models\Space;
use humhub\modules\space\models\Membership;
use Yii;
use yii\web\Response;

class MembershipController extends Controller
{
    protected $access = ControllerAccess::class;

    public static function state(Space $space): array
    {
        $member = $space->isMember();
        $record = $space->getMembership();
        return [
            'canReview' => self::canReview($space),
            'applicationPending' => $record !== null && (int) $record->status === Membership::STATUS_APPLICANT,
            'canApply' => $record === null && !$space->isArchived()
                && (int) $space->visibility !== Space::VISIBILITY_NONE
                && (int) $space->join_policy === Space::JOIN_POLICY_APPLICATION && $space->canJoin(),
            'member' => $member,
            'canJoin' => !$space->isArchived() && (int) $space->visibility !== Space::VISIBILITY_NONE
                && $space->canJoinFree(),
            'canLeave' => $member && !$space->isSpaceOwner() && $space->canLeave(),
        ];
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
        $userId = Yii::$app->user->id;
        if ($userId === null) {
            return $this->fail(401, 'sign-in');
        }

        $id = $request->post('id');
        $member = $request->post('member');
        $operation = $request->post('operation');
        $applying = $operation === 'apply';
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || ($applying ? $member !== null : ($operation !== null || !in_array($member, ['0', '1'], true)))) {
            return $this->fail(400, 'invalid-membership');
        }
        $message = $request->post('message');
        if ($applying && (!is_string($message) || trim($message) === '' || !mb_check_encoding($message, 'UTF-8')
            || mb_strlen($message) > 1000)) {
            return $this->fail(400, 'invalid-message');
        }
        $lock = "inkframe.membership.$userId." . (int) $id;
        if (!Yii::$app->mutex->acquire($lock, 5)) {
            return $this->fail(503, 'retry');
        }
        try {
            $space = Space::find()->visible()->filterBlockedSpaces()->andWhere(['space.id' => (int) $id])->one();
            if ($space === null || ((int) $space->visibility === Space::VISIBILITY_NONE && !$space->isMember())) {
                return $this->fail(404, 'not-found');
            }
            $state = self::state($space);
            if ($applying) {
                if ($state['applicationPending'] || $state['member']) {
                    return ['version' => 1] + $state;
                }
                if (!$state['canApply']) {
                    return $this->fail(403, 'application-forbidden');
                }
                $space->requestMembership((int) $userId, trim($message));
                $state = self::state($space);
                if (!$state['applicationPending'] && !$state['member']) {
                    return $this->fail(422, 'application-failed');
                }
                return ['version' => 1] + $state;
            }
            if ($member === '1' && !$state['member']) {
                if (!$state['canJoin']) {
                    return $this->fail(403, 'join-forbidden');
                }
                if (!$space->addMember((int) $userId)) {
                    return $this->fail(422, 'join-failed');
                }
            } elseif ($member === '0' && $state['member']) {
                if (!$state['canLeave']) {
                    return $this->fail(403, 'leave-forbidden');
                }
                if (!$space->removeMember((int) $userId)) {
                    return $this->fail(422, 'leave-failed');
                }
            }
            return ['version' => 1, 'member' => $member === '1'];
        } finally {
            Yii::$app->mutex->release($lock);
        }
    }

    private static function canReview(Space $space): bool
    {
        $viewer = Yii::$app->user->identity;
        return $viewer !== null && ($viewer->isSystemAdmin()
            || Yii::$app->user->permissionManager->can(ManageSpaces::class)
            || in_array($space->getUserGroup($viewer), [Space::USERGROUP_ADMIN, Space::USERGROUP_OWNER], true));
    }

    public function actionApplications(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        if (!$request->isGet && !$request->isPost) {
            $response->headers->set('Allow', 'GET, POST');
            return $this->fail(405, 'method');
        }
        if (Yii::$app->user->isGuest) {
            return $this->fail(401, 'sign-in');
        }
        $id = $request->get('id');
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1) {
            return $this->fail(400, 'invalid-club');
        }
        $space = Space::find()->visible()->filterBlockedSpaces()->andWhere(['space.id' => (int) $id])->one();
        if ($space === null || !self::canReview($space)) {
            return $this->fail(404, 'not-found');
        }
        if ($request->isPost) {
            return $this->reviewApplication($space, $request->post('application'), $request->post('decision'));
        }
        $after = $request->get('after');
        if ($after !== null && (!is_string($after) || !ctype_digit($after) || (int) $after < 1)) {
            return $this->fail(400, 'invalid-cursor');
        }
        $query = Membership::find()->where(['space_id' => $space->id, 'status' => Membership::STATUS_APPLICANT])
            ->with('user')->orderBy(['id' => SORT_ASC])->limit(26);
        if ($after !== null) {
            $query->andWhere(['>', 'id', (int) $after]);
        }
        $applications = [];
        $last = $next = null;
        foreach ($query->all() as $index => $application) {
            if ($index === 25) {
                $next = $last;
                break;
            }
            $last = (int) $application->id;
            if ($application->user === null) {
                continue;
            }
            $applications[] = [
                'id' => $last,
                'name' => $application->user->displayName,
                'message' => mb_substr((string) $application->request_message, 0, 1000),
            ];
        }
        return ['version' => 1, 'applications' => $applications, 'next' => $next, 'csrf' => $request->getCsrfToken()];
    }

    private function reviewApplication(Space $space, mixed $id, mixed $decision): array
    {
        if (!is_string($id) || !ctype_digit($id) || (int) $id < 1
            || !in_array($decision, ['approve', 'decline'], true)) {
            return $this->fail(400, 'invalid-decision');
        }
        $target = Membership::findOne(['id' => (int) $id, 'space_id' => $space->id]);
        if ($target === null) {
            return $this->fail(404, 'application-unavailable');
        }
        $userId = (int) $target->user_id;
        $lock = "inkframe.membership.$userId." . $space->id;
        if (!Yii::$app->mutex->acquire($lock, 5)) {
            return $this->fail(503, 'retry');
        }
        try {
            return Membership::getDb()->transaction(function ($db) use ($space, $id, $userId, $decision) {
                $row = $db->createCommand(
                    'SELECT status FROM {{%space_membership}} WHERE id = :id AND space_id = :space FOR UPDATE',
                    [':id' => (int) $id, ':space' => $space->id]
                )->queryScalar();
                if ($row === false || (int) $row !== Membership::STATUS_APPLICANT) {
                    return $this->fail(409, 'application-already-reviewed');
                }
                Membership::unsetCache($space->id, $userId);
                $ok = $decision === 'approve' ? $space->addMember($userId) : $space->removeMember($userId);
                return $ok ? ['version' => 1, 'decision' => $decision] : $this->fail(422, 'review-failed');
            });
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
