<?php

use yii\db\Migration;

class m261212_050000_saved_posts extends Migration
{
    public function safeUp()
    {
        $table = '{{%inkframe_saved_post}}';
        $this->createTable($table, [
            'id' => $this->primaryKey(),
            'user_id' => $this->integer()->notNull(),
            'content_id' => $this->integer()->notNull(),
        ]);
        $this->createIndex('uq_inkframe_saved_post_owner', $table, ['user_id', 'content_id'], true);
        $this->createIndex('ix_inkframe_saved_post_page', $table, ['user_id', 'id']);
        $this->addForeignKey('fk_inkframe_saved_post_user', $table, 'user_id', '{{%user}}', 'id', 'CASCADE');
        $this->addForeignKey('fk_inkframe_saved_post_content', $table, 'content_id', '{{%content}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_saved_post}}');
    }
}
