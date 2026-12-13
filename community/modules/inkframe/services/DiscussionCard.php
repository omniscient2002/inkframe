<?php

namespace inkframe\community\services;

use humhub\modules\content\models\Content;
use humhub\modules\like\services\LikeService;
use humhub\modules\space\models\Space;
use humhub\modules\post\models\Post;
use humhub\modules\user\models\User;
use inkframe\community\controllers\PeopleController;
use inkframe\community\controllers\ReportsController;

final class DiscussionCard
{
    public static function fromPost(Post $post, User $viewer, bool $saved): array
    {
        $content = $post->content;
        $container = $content->container;
        $space = $container instanceof Space ? $container : null;
        return [
            'id' => (int) $content->id, 'saved' => $saved,
            ...PostVote::state(new LikeService($post, $viewer), (int) $content->id, (int) $viewer->id),
            'author' => $content->createdBy->displayName,
            'authorProfile' => PeopleController::authorProfile($content->createdBy, $viewer),
            'club' => $space?->name,
            ...PostSpoiler::preview($post),
            'membersOnly' => (int) $content->visibility === Content::VISIBILITY_PRIVATE
                || ($space !== null && (int) $space->visibility === Space::VISIBILITY_NONE),
            'reportReasons' => ReportsController::reasons($post),
            'reported' => ReportsController::received($post),
            'url' => $content->getUrl(),
        ];
    }
}
