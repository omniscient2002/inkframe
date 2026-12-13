<?php

namespace inkframe\community\services;

use humhub\modules\like\models\Like;
use humhub\modules\like\services\LikeService;
use yii\db\Query;

final class PostVote
{
    public const TABLE = '{{%inkframe_post_downvote}}';

    public static function state(LikeService $like, int $contentId, int $userId): array
    {
        $liked = $like->hasLiked();
        $likes = $like->getCount();
        $upvotes = Like::find()->andWhere('like.created_by = downvote.user_id');
        $like->addScopeQueryCondition($upvotes);
        $downvotes = (new Query())->from(['downvote' => self::TABLE])
            ->where(['downvote.content_id' => $contentId])
            ->andWhere(['not exists', $upvotes]);
        $downvoted = !$liked && (clone $downvotes)->andWhere(['downvote.user_id' => $userId])->exists();

        return [
            'canLike' => $like->canLike(),
            'liked' => $liked,
            'likes' => $likes,
            'vote' => $liked ? 1 : ($downvoted ? -1 : 0),
            'score' => $likes - (int) $downvotes->count(),
        ];
    }
}
