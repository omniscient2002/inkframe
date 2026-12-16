<?php

namespace inkframe\community\services;

final class DiscoveryRanking
{
    public const PAGE_SIZE = 8;

    public const TOPICS = [
        'comics' => 'Comics', 'manga' => 'Manga', 'books' => 'Books',
        'audiobooks' => 'Audiobooks', 'music' => 'Music', 'film' => 'Film',
        'fantasy' => 'Fantasy', 'sci-fi' => 'Science fiction', 'mystery' => 'Mystery',
        'nonfiction' => 'Nonfiction',
    ];

    public static function dominantSource(array $components): string
    {
        arsort($components, SORT_NUMERIC);
        $name = array_key_first($components);
        return $name !== null && $components[$name] > 0 ? $name : '';
    }

    public static function order(array $candidates, bool $explore = false): array
    {
        $ranked = [];
        $topicCounts = [];
        $sourceCounts = [];
        while ($candidates && count($ranked) < self::PAGE_SIZE) {
            usort($candidates, static function ($a, $b) use ($topicCounts, $sourceCounts) {
                $adjusted = static function ($item) use ($topicCounts, $sourceCounts) {
                    $topicCount = $topicCounts[$item['topic'] ?? ''] ?? 0;
                    $sourceCount = $sourceCounts[$item['source'] ?? ''] ?? 0;
                    return $item['score'] / (1 + .35 * $topicCount + .12 * min(2, $sourceCount));
                };
                return ($adjusted($b) <=> $adjusted($a)) ?: ($b['id'] <=> $a['id']);
            });
            $choice = array_shift($candidates);
            if ($explore && count($ranked) === self::PAGE_SIZE - 1
                && empty($choice['explore']) && !array_filter($ranked, static fn($item) => !empty($item['explore']))) {
                foreach ($candidates as $candidate) {
                    if (!empty($candidate['explore']) && $candidate['score'] >= $choice['score'] * .65) {
                        $choice = $candidate;
                        break;
                    }
                }
            }
            $topic = $choice['topic'] ?? '';
            if ($topic !== '') {
                $topicCounts[$topic] = ($topicCounts[$topic] ?? 0) + 1;
            }
            $source = $choice['source'] ?? '';
            if ($source !== '') {
                $sourceCounts[$source] = ($sourceCounts[$source] ?? 0) + 1;
            }
            $ranked[] = $choice;
        }
        return array_map(static function ($item) {
            unset($item['score'], $item['topic'], $item['source'], $item['explore']);
            return $item;
        }, $ranked);
    }
}
