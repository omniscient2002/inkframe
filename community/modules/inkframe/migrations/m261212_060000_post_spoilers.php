<?php

use yii\db\Migration;

class m261212_060000_post_spoilers extends Migration
{
    public function safeUp()
    {
        $table = '{{%inkframe_post_spoiler}}';
        $this->createTable($table, ['content_id' => $this->integer()->notNull()]);
        $this->addPrimaryKey('pk_inkframe_post_spoiler', $table, 'content_id');
        $this->addForeignKey('fk_inkframe_post_spoiler_content', $table, 'content_id', '{{%content}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_post_spoiler}}');
    }
}
