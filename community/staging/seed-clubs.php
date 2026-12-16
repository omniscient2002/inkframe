<?php

use humhub\components\console\Application;
use humhub\modules\content\models\Content;
use humhub\modules\file\models\File;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\user\models\User;
use humhub\services\BootstrapService;

$loader = require '/opt/humhub/protected/vendor/autoload.php';
Dotenv\Dotenv::createImmutable('/app', '.env')->safeLoad();
$loader->addClassMap([BootstrapService::class => '/opt/humhub/protected/humhub/services/BootstrapService.php']);
$bootstrap = new BootstrapService();
$bootstrap->setPaths(config: '/data/config');
(new ReflectionMethod($bootstrap, 'prepare'))->invoke($bootstrap);
$app = new Application($bootstrap->getConfig('console'));

$owner = User::findOne(['username' => 'stageadmin', 'email' => 'admin@example.invalid']);
$reader = User::findOne(['username' => 'stage_reader', 'email' => 'stage_reader@example.invalid']);
$outsider = User::findOne(['username' => 'stage_collector', 'email' => 'stage_collector@example.invalid']);
if (!$owner || !$reader || !$outsider) {
    throw new RuntimeException('Synthetic staging accounts are required.');
}

$app->user->setIdentity($owner);

$membership = getenv('INKFRAME_FIXTURE_MEMBERSHIP') ?: 'grant';
if (!in_array($membership, ['grant', 'revoke'], true)) {
    throw new InvalidArgumentException('Expected grant or revoke for the synthetic reader.');
}

$transaction = $app->db->beginTransaction();
try {
    $app->getModule('user')->settings->set('auth.allowGuestAccess', '0');
    $app->getModule('user')->settings->set('auth.anonymousRegistration', '0');
    $fixtures = [];
    foreach (['open', 'invite'] as $audience) {
        $public = $audience === 'open';
        $slug = 'inkframe-stage-' . $audience;
        $name = $public ? 'Inkframe Stage Open Club' : 'Inkframe Stage Invite Club';
        $space = Space::findOne(['name' => $name, 'created_by' => $owner->id]);
        if (!$space) {
            $space = new Space();
            $space->name = $name;
            $space->description = 'Synthetic club for Inkframe staging access checks.';
            $space->url = $slug;
            $space->created_by = $owner->id;
            $space->visibility = $public ? Space::VISIBILITY_REGISTERED_ONLY : Space::VISIBILITY_NONE;
            $space->join_policy = $public ? Space::JOIN_POLICY_FREE : Space::JOIN_POLICY_NONE;
            if (!$space->save()) {
                throw new RuntimeException(json_encode($space->getErrors()));
            }
        }
        if ((int) $space->created_by !== (int) $owner->id) {
            throw new RuntimeException('Unexpected staging club owner.');
        }

        if ($space->description === null) {
            $space->description = 'Synthetic club for Inkframe staging access checks.';
            if (!$space->save()) {
                throw new RuntimeException(json_encode($space->getErrors()));
            }
        }

        if (!$public) {
            $changed = $membership === 'grant'
                ? ($space->isMember($reader->id) || $space->addMember($reader->id))
                : $space->removeMember($reader->id);
            if (!$changed || $space->isMember($reader->id) !== ($membership === 'grant')) {
                throw new RuntimeException('Could not set synthetic club membership.');
            }
        }

        $message = 'Inkframe staging fixture ' . $audience . ' ' . $space->guid;
        $post = Post::findOne(['message' => $message]);
        if (!$post) {
            $post = new Post($space, $public ? Content::VISIBILITY_PUBLIC : Content::VISIBILITY_PRIVATE);
            $post->message = $message;
            $post->content->created_by = $owner->id;
            if (!$post->save()) {
                throw new RuntimeException(json_encode($post->getErrors()));
            }
        }
        $fixtures[$audience] = ['id' => $post->content->id, 'spaceId' => (int) $space->id, 'slug' => $space->url, 'message' => $message];
        if (!$public) {
            $name = 'inkframe-private-fixture.txt';
            $attachment = $post->fileManager->find()->andWhere(['file_name' => $name])->one();
            $body = 'Synthetic private attachment ' . $space->guid;
            if (!$attachment) {
                $attachment = new File();
                $attachment->file_name = $name;
                $attachment->mime_type = 'text/plain';
                $attachment->created_by = $owner->id;
                if (!$attachment->save()) {
                    throw new RuntimeException(json_encode($attachment->getErrors()));
                }
                $attachment->setStoredFileContent($body);
                $post->fileManager->attach($attachment);
            }
            if (!$attachment->isAssignedTo($post)) {
                throw new RuntimeException('The synthetic attachment was not assigned to the post.');
            }
            $fixtures[$audience]['attachment'] = [
                'id' => (int) $attachment->id,
                'query' => ['guid' => $attachment->guid, 'hash_sha1' => $attachment->getHash(8)],
                'body' => $body,
            ];
        }
    }
    $profileText = 'Inkframe staging profile post from Stage Collector.';
    $profilePost = Post::findOne(['message' => $profileText]);
    if (!$profilePost) {
        $profilePost = new Post($outsider, Content::VISIBILITY_PUBLIC);
        $profilePost->message = $profileText;
        $profilePost->content->created_by = $outsider->id;
        if (!$profilePost->save()) {
            throw new RuntimeException(json_encode($profilePost->getErrors()));
        }
    }
    $fixtures['open']['profilePost'] = [
        'id' => (int) $profilePost->content->id,
        'authorId' => (int) $outsider->id,
        'message' => $profileText,
    ];
    if (getenv('INKFRAME_SEED_PILOT') === '1') {
        (require '/tmp/inkframe-seed-pilot-clubs.php')($owner);
    }
    $transaction->commit();
    echo json_encode($fixtures, JSON_THROW_ON_ERROR) . PHP_EOL;
} catch (Throwable $error) {
    $transaction->rollBack();
    throw $error;
}
