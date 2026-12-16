<?php

use yii\db\Migration;

/**
 * Adds composite covering indexes for high-concurrency Feed (New / Hot / Top),
 * For You, Discover, and Vote queries when serving thousands of concurrent members.
 */
class m261215_000000_scale_indexes extends Migration
{
    private function createIndexIfMissing(string $name, string $table, array $columns): void
    {
        $schema = $this->db->getTableSchema($table, true);
        if ($schema === null) {
            return;
        }
        $existing = $this->db->createCommand(
            'SHOW INDEX FROM ' . $this->db->quoteTableName($this->db->schema->getRawTableName($table)) . ' WHERE Key_name = :name',
            [':name' => $name]
        )->queryOne();
        if ($existing === false) {
            $this->createIndex($name, $table, $columns);
        }
    }

    private function dropIndexIfExists(string $name, string $table): void
    {
        $schema = $this->db->getTableSchema($table, true);
        if ($schema === null) {
            return;
        }
        $existing = $this->db->createCommand(
            'SHOW INDEX FROM ' . $this->db->quoteTableName($this->db->schema->getRawTableName($table)) . ' WHERE Key_name = :name',
            [':name' => $name]
        )->queryOne();
        if ($existing !== false) {
            $this->dropIndex($name, $table);
        }
    }

    public function safeUp()
    {
        // Speeds up FeedController::topPosts & ForYou 7-day windowed scans
        $this->createIndexIfMissing(
            'ix_inkframe_content_stream_window',
            '{{%content}}',
            ['object_model', 'state', 'created_at', 'id']
        );

        // Speeds up net-vote subqueries & user like state lookups in FeedController / PostVote
        $this->createIndexIfMissing(
            'ix_inkframe_like_content_addon_user',
            '{{%like}}',
            ['content_id', 'content_addon_record_id', 'created_by']
        );

        // Speeds up Hot-sort 48h distinct participant aggregation
        $this->createIndexIfMissing(
            'ix_inkframe_comment_hot_participants',
            '{{%comment}}',
            ['object_model', 'object_id', 'created_at', 'created_by']
        );

        // Speeds up per-user downvote lookup & cleanup on account deletion
        $this->createIndexIfMissing(
            'ix_inkframe_downvote_user_content',
            '{{%inkframe_post_downvote}}',
            ['user_id', 'content_id']
        );
    }

    public function safeDown()
    {
        $this->dropIndexIfExists('ix_inkframe_downvote_user_content', '{{%inkframe_post_downvote}}');
        $this->dropIndexIfExists('ix_inkframe_comment_hot_participants', '{{%comment}}');
        $this->dropIndexIfExists('ix_inkframe_like_content_addon_user', '{{%like}}');
        $this->dropIndexIfExists('ix_inkframe_content_stream_window', '{{%content}}');
    }
}
