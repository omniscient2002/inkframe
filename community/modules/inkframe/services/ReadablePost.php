<?php

namespace inkframe\community\services;

use humhub\modules\content\models\Content;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\user\models\User;

final class ReadablePost
{
    public static function allowsAuthor(?User $author, User $viewer): bool
    {
        return $author !== null && !$viewer->isBlockedForUser($author) && !$author->isBlockedForUser($viewer);
    }

    public static function find(int $id, User $member): ?Post
    {
        $post = Post::find()->readable()->andWhere([
            'content.id' => $id,
            'content.state' => Content::STATE_PUBLISHED,
        ])->one();
        if ($post === null || !$post->content->canView($member)
            || !self::allowsAuthor($post->content->createdBy, $member)) {
            return null;
        }
        $space = $post->content->container;
        if ($space instanceof Space && (
            !Space::find()->visible()->filterBlockedSpaces()->andWhere(['space.id' => $space->id])->exists()
            || ((int) $space->visibility === Space::VISIBILITY_NONE && !$space->isMember($member->id))
        )) {
            return null;
        }
        return $post;
    }
}
