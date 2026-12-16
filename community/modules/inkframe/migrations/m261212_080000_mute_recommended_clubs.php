<?php

use yii\db\Migration;

class m261212_080000_mute_recommended_clubs extends Migration
{
    public function safeUp()
    {
        $table = '{{%inkframe_muted_recommendation_club}}';
        $this->createTable($table, [
            'user_id' => $this->integer()->notNull(),
            'space_id' => $this->integer()->notNull(),
        ]);
        $this->addPrimaryKey('pk_inkframe_muted_rec_club', $table, ['user_id', 'space_id']);
        $this->addForeignKey('fk_inkframe_muted_club_user', $table, 'user_id', '{{%user}}', 'id', 'CASCADE');
        $this->addForeignKey('fk_inkframe_muted_club_space', $table, 'space_id', '{{%space}}', 'id', 'CASCADE');
    }

    public function safeDown()
    {
        $this->dropTable('{{%inkframe_muted_recommendation_club}}');
    }
}
