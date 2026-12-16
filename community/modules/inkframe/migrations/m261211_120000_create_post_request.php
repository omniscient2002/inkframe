<?php

use yii\db\Migration;

class m261211_120000_create_post_request extends Migration
{
    public function up()
    {
        $this->createTable('{{%inkframe_post_request}}', [
            'user_id' => $this->integer()->notNull(),
            'request_id' => $this->char(36)->notNull(),
            'fingerprint' => $this->char(64)->notNull(),
            'content_id' => $this->integer(),
        ]);
        $this->addPrimaryKey('pk_inkframe_post_request', '{{%inkframe_post_request}}', ['user_id', 'request_id']);
        $this->addForeignKey('fk_inkframe_post_request_user', '{{%inkframe_post_request}}',
            'user_id', '{{%user}}', 'id', 'CASCADE');
    }

    public function down()
    {
        $this->dropTable('{{%inkframe_post_request}}');
    }
}
