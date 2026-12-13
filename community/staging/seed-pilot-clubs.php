<?php

use humhub\modules\content\models\Content;
use humhub\modules\content\models\ContentContainerTagRelation;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Space;
use humhub\modules\user\models\User;

return static function (User $owner): void {
    $clubs = [
        ['Inkframe Pilot · Comics & Manga', 'Panel art, manga layouts, and graphic novels.', ['Comics', 'Manga'],
            'Which opening page made you want to keep reading, and what did its layout do well?'],
        ['Inkframe Pilot · Book Club', 'Book discussions across print, ebooks, and audiobooks.', ['Books', 'Audiobooks'],
            'Which book would you pair with a completely different genre for a club discussion?'],
        ['Inkframe Pilot · Music', 'Album listening, recommendations, and music discussion.', ['Music'],
            'Pick one album for a focused listen. What makes it rewarding from start to finish?'],
    ];
    foreach ($clubs as [$name, $description, $tags, $prompt]) {
        $space = Space::findOne(['name' => $name]);
        if ($space && ((int) $space->created_by !== (int) $owner->id
            || (int) $space->visibility !== Space::VISIBILITY_REGISTERED_ONLY)) {
            throw new RuntimeException('Existing space is not the expected synthetic pilot club.');
        }
        if (!$space) {
            $space = new Space();
            $space->name = $name;
            $space->description = $description;
            $space->created_by = $owner->id;
            $space->visibility = Space::VISIBILITY_REGISTERED_ONLY;
            $space->join_policy = Space::JOIN_POLICY_FREE;
            if (!$space->save()) {
                throw new RuntimeException(json_encode($space->errors, JSON_THROW_ON_ERROR));
            }
            ContentContainerTagRelation::updateByContainer($space, $tags);
        }

        $message = "[Synthetic staging discussion]\n\n$prompt";
        if (!Post::find()->contentContainer($space)->andWhere(['post.message' => $message])->exists()) {
            $post = new Post($space, Content::VISIBILITY_PUBLIC);
            $post->title = 'Pilot discussion starter';
            $post->message = $message;
            $post->content->created_by = $owner->id;
            if (!$post->save()) {
                throw new RuntimeException(json_encode($post->errors, JSON_THROW_ON_ERROR));
            }
        }
    }
};
