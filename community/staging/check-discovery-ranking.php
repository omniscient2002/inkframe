<?php

use inkframe\community\services\DiscoveryRanking;

require getenv('INKFRAME_RANKER_FILE') ?: __DIR__ . '/../modules/inkframe/services/DiscoveryRanking.php';

function check(bool $condition, string $message): void
{
    if (!$condition) {
        throw new RuntimeException($message);
    }
}

$clubs = [];
for ($id = 1; $id <= 8; $id++) {
    $clubs[] = ['id' => $id, 'score' => .20, 'topic' => "topic-$id"];
}
$clubs[] = ['id' => 9, 'score' => .15, 'topic' => 'manga', 'explore' => true];
$clubs[] = ['id' => 10, 'score' => .02, 'topic' => 'books', 'explore' => true];
$ordered = DiscoveryRanking::order($clubs, true);
check(array_column($ordered, 'id') === [8, 7, 6, 5, 4, 3, 2, 9], 'Exploration should only replace the last slot.');
check(array_keys($ordered[7]) === ['id'], 'Internal ranking signals must not appear in the response.');
check(!in_array(9, array_column(DiscoveryRanking::order($clubs), 'id'), true), 'People must not use club exploration.');
$clubs[8]['score'] = .10;
check(!in_array(9, array_column(DiscoveryRanking::order($clubs, true), 'id'), true), 'Weak candidates must not be promoted.');
$cluster = [
    ['id' => 1, 'topic' => 'manga', 'score' => .20],
    ['id' => 2, 'topic' => 'manga', 'score' => .20],
    ['id' => 3, 'topic' => 'books', 'score' => .16],
];
check(array_column(DiscoveryRanking::order($cluster), 'id') === [2, 3, 1], 'Repeated topics should lose rank after the first result.');
$sources = [
    ['id' => 1, 'topic' => 'manga', 'source' => 'interest', 'score' => .20],
    ['id' => 2, 'topic' => 'books', 'source' => 'interest', 'score' => .20],
    ['id' => 3, 'topic' => 'film', 'source' => 'connections', 'score' => .19],
    ['id' => 4, 'topic' => '', 'source' => 'activity', 'score' => .03],
];
check(array_column(DiscoveryRanking::order($sources), 'id') === [2, 3, 1, 4],
    'Mix similarly relevant sources without promoting a weak candidate.');
check(DiscoveryRanking::dominantSource(['interest' => 0.0, 'roster' => 0.0]) === '',
    'A candidate without positive signals has no dominant source.');
check(DiscoveryRanking::dominantSource(['interest' => .1, 'roster' => .2]) === 'roster',
    'The strongest positive contribution determines the source.');
echo "Discovery ranking verified: reserved slot, quality floor, deterministic ties, topic and source diversity.\n";
