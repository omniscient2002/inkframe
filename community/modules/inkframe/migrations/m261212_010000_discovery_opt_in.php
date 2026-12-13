<?php

use yii\db\Migration;

class m261212_010000_discovery_opt_in extends Migration
{
    public function safeUp()
    {
        $this->createTable('{{%inkframe_discovery_preference}}', [
            'user_id' => $this->integer()->notNull(),
            'share_interests' => $this->boolean()->notNull()->defaultValue(false),
        ]);
        $this->addPrimaryKey('pk_inkframe_discovery_preference', '{{%inkframe_discovery_preference}}', 'user_id');
        $this->addForeignKey('fk_inkframe_discovery_preference_user', '{{%inkframe_discovery_preference}}',
            'user_id', '{{%user}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_discovery_preference}}');
    }
}
