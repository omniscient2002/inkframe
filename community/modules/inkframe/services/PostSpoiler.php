<?php

namespace inkframe\community\services;

use humhub\modules\content\widgets\richtext\converter\RichTextToPlainTextConverter;
use humhub\modules\post\models\Post;
use humhub\modules\topic\models\Topic;
use yii\db\Query;

final class PostSpoiler
{
    public const TABLE = '{{%inkframe_post_spoiler}}';

    public static function marked(int $contentId): bool
    {
        return (new Query())->from(self::TABLE)->where(['content_id' => $contentId])->exists();
    }

    public static function preview(Post $post): array
    {
        $spoiler = self::marked((int) $post->content->id);
        $topics = $spoiler ? [] : Topic::findByContent($post->content)
            ->select(['content_tag.id', 'content_tag.name'])->orderBy(['content_tag.name' => SORT_ASC, 'content_tag.id' => SORT_ASC])
            ->limit(3)->asArray()->all();
        return [
            'spoiler' => $spoiler,
            'labels' => array_column($topics, 'name'),
            'topicLabels' => array_map(static fn($topic) => ['id' => (int) $topic['id'], 'name' => $topic['name']], $topics),
            'title' => $spoiler ? '' : ($post->title ?? ''),
            'text' => $spoiler ? '' : mb_substr(RichTextToPlainTextConverter::process($post->message), 0, 2000),
        ];
    }
}
