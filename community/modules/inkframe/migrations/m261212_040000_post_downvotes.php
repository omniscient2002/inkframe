<?php

use yii\db\Migration;

class m261212_040000_post_downvotes extends Migration
{
    public function safeUp()
    {
        $table = '{{%inkframe_post_downvote}}';
        $this->createTable($table, [
            'content_id' => $this->integer()->notNull(),
            'user_id' => $this->integer()->notNull(),
        ]);
        $this->addPrimaryKey('pk_inkframe_post_downvote', $table, ['content_id', 'user_id']);
        $this->addForeignKey('fk_inkframe_downvote_content', $table, 'content_id', '{{%content}}', 'id', 'CASCADE');
        $this->addForeignKey('fk_inkframe_downvote_user', $table, 'user_id', '{{%user}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_post_downvote}}');
    }
}
