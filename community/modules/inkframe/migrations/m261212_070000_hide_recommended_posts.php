<?php

use yii\db\Migration;

class m261212_070000_hide_recommended_posts extends Migration
{
    public function safeUp()
    {
        $table = '{{%inkframe_hidden_recommendation}}';
        $this->createTable($table, [
            'user_id' => $this->integer()->notNull(),
            'content_id' => $this->integer()->notNull(),
        ]);
        $this->addPrimaryKey('pk_inkframe_hidden_recommendation', $table, ['user_id', 'content_id']);
        $this->addForeignKey('fk_inkframe_hidden_rec_user', $table, 'user_id', '{{%user}}', 'id', 'CASCADE');
        $this->addForeignKey('fk_inkframe_hidden_rec_content', $table, 'content_id', '{{%content}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_hidden_recommendation}}');
    }
}
