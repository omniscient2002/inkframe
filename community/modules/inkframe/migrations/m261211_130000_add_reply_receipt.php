<?php

use yii\db\Migration;

class m261211_130000_add_reply_receipt extends Migration
{
    public function up()
    {
        $this->addColumn('{{%inkframe_post_request}}', 'reply_id', $this->integer());
    }

    public function down()
    {
        $this->dropColumn('{{%inkframe_post_request}}', 'reply_id');
    }
}
