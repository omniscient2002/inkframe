<?php

use yii\db\Migration;

class m261212_000000_discovery_preferences extends Migration
{
    public function safeUp()
    {
        $this->createTable('{{%inkframe_interest}}', [
            'user_id' => $this->integer()->notNull(),
            'topic' => $this->string(32)->notNull(),
        ]);
        $this->addPrimaryKey('pk_inkframe_interest', '{{%inkframe_interest}}', ['user_id', 'topic']);
        $this->createIndex('ix_inkframe_interest_topic', '{{%inkframe_interest}}', ['topic', 'user_id']);
        $this->addForeignKey('fk_interest_user', '{{%inkframe_interest}}', 'user_id', '{{%user}}', 'id', 'CASCADE');
        $this->createTable('{{%inkframe_dismissal}}', [
            'user_id' => $this->integer()->notNull(),
            'kind' => $this->string(8)->notNull(),
            'entity_id' => $this->integer()->notNull(),
        ]);
        $this->addPrimaryKey('pk_inkframe_dismissal', '{{%inkframe_dismissal}}', ['user_id', 'kind', 'entity_id']);
        $this->addForeignKey('fk_dismissal_user', '{{%inkframe_dismissal}}', 'user_id', '{{%user}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_dismissal}}');
        $this->dropTable('{{%inkframe_interest}}');
    }
}
