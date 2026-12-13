<?php

use yii\db\Migration;

class m261212_020000_discovery_muted_topics extends Migration
{
    public function safeUp()
    {
        $this->addColumn('{{%inkframe_discovery_preference}}', 'muted_topics', $this->string(150)->notNull()->defaultValue(''));
    }

    public function safeDown()
    {
        $this->dropColumn('{{%inkframe_discovery_preference}}', 'muted_topics');
    }
}
