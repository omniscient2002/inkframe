<?php

use yii\db\Migration;

class m261212_030000_discovery_interest_review extends Migration
{
    public function safeUp()
    {
        $this->addColumn('{{%inkframe_discovery_preference}}', 'interests_reviewed', $this->boolean()->notNull()->defaultValue(false));
    }

    public function safeDown()
    {
        $this->dropColumn('{{%inkframe_discovery_preference}}', 'interests_reviewed');
    }
}
