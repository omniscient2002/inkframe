<?php

namespace inkframe\community\controllers;

use humhub\components\access\ControllerAccess;
use humhub\components\Controller;
use humhub\modules\comment\models\Comment;
use humhub\modules\content\components\ActiveQueryContent;
use humhub\modules\content\models\Content;
use humhub\modules\post\models\Post;
use humhub\modules\space\models\Membership;
use humhub\modules\space\models\Space;
use humhub\modules\space\permissions\SpaceDirectoryAccess;
use humhub\modules\user\models\User;
use humhub\modules\user\permissions\PeopleAccess;
use inkframe\community\services\DiscussionCard;
use inkframe\community\services\PostSpoiler;
use inkframe\community\services\ReadablePost;
use inkframe\community\services\DiscoveryRanking;
use Yii;
use yii\db\Expression;
use yii\db\Query;
use yii\web\Response;

class DiscoverController extends Controller
{
    protected $access = ControllerAccess::class;

    private const CURSOR_TTL = 900;

    public function actionIndex(): array
    {
        $request = Yii::$app->request;
        $response = Yii::$app->response;
        $response->format = Response::FORMAT_JSON;
        $response->headers->set('Cache-Control', 'private, no-store');
        $viewer = Yii::$app->user->identity;
        if ($viewer === null) {
            return $this->error(401, 'sign-in');
        }
        if ($request->isPost) {
            $operation = $request->post('operation');
            if ($operation === 'interests') {
                $input = $request->post('topics');
                $share = $request->post('share');
                if (!is_string($input) || strlen($input) > 150
                    || ($share !== null && !in_array($share, ['0', '1'], true))) {
                    return $this->error(400, 'invalid-topics');
                }
                $topics = $input === '' ? [] : array_values(array_unique(explode(',', $input)));
                if (count($topics) > 6 || array_diff($topics, array_keys(DiscoveryRanking::TOPICS))) {
                    return $this->error(400, 'invalid-topics');
                }
                if (!Yii::$app->mutex->acquire('inkframe.interests.' . $viewer->id, 5)) {
                    return $this->error(503, 'retry');
                }
                try {
                    Yii::$app->db->transaction(function ($db) use ($viewer, $topics, $share) {
                        $db->createCommand()->delete('{{%inkframe_interest}}', ['user_id' => $viewer->id])->execute();
                        $preference = ['user_id' => $viewer->id, 'interests_reviewed' => true];
                        if ($share !== null) {
                            $preference['share_interests'] = (int) $share;
                        }
                        $db->createCommand()->upsert('{{%inkframe_discovery_preference}}', $preference)->execute();
                        if ($topics !== []) {
                            $rows = array_map(fn($topic) => [$viewer->id, $topic], $topics);
                            $db->createCommand()->batchInsert('{{%inkframe_interest}}', ['user_id', 'topic'], $rows)->execute();
                        }
                    });
                } finally {
                    Yii::$app->mutex->release('inkframe.interests.' . $viewer->id);
                }
            } elseif ($operation === 'skip-interests') {
                Yii::$app->db->createCommand()->upsert('{{%inkframe_discovery_preference}}', [
                    'user_id' => $viewer->id, 'interests_reviewed' => true,
                ])->execute();
            } elseif ($operation === 'share-interests') {
                $share = $request->post('share');
                if (!in_array($share, ['0', '1'], true)) {
                    return $this->error(400, 'invalid-sharing');
                }
                Yii::$app->db->createCommand()->upsert('{{%inkframe_discovery_preference}}', [
                    'user_id' => $viewer->id, 'share_interests' => (int) $share,
                ])->execute();
            } elseif ($operation === 'mute-topics') {
                $input = $request->post('topics');
                if (!is_string($input) || strlen($input) > 150) {
                    return $this->error(400, 'invalid-topics');
                }
                $muted = $input === '' ? [] : array_values(array_unique(explode(',', $input)));
                if (array_diff($muted, array_keys(DiscoveryRanking::TOPICS))) {
                    return $this->error(400, 'invalid-topics');
                }
                sort($muted, SORT_STRING);
                Yii::$app->db->createCommand()->upsert('{{%inkframe_discovery_preference}}', [
                    'user_id' => $viewer->id, 'muted_topics' => implode(',', $muted),
                ])->execute();
            } elseif ($operation === 'reset-dismissals') {
                Yii::$app->db->createCommand()->delete('{{%inkframe_dismissal}}', ['user_id' => $viewer->id])->execute();
            } elseif (in_array($operation, ['dismiss', 'restore'], true)) {
                $kind = $request->post('kind');
                $id = $request->post('id');
                if (!in_array($kind, ['people', 'clubs'], true) || !is_string($id)
                    || !ctype_digit($id) || (int) $id < 1 || (int) $id > 2147483647) {
                    return $this->error(400, 'invalid-entity');
                }
                $dismissal = ['user_id' => $viewer->id, 'kind' => $kind, 'entity_id' => (int) $id];
                $command = Yii::$app->db->createCommand();
                if ($operation === 'dismiss') {
                    $command->upsert('{{%inkframe_dismissal}}', $dismissal, false)->execute();
                } else {
                    $command->delete('{{%inkframe_dismissal}}', $dismissal)->execute();
                }
            } else {
                return $this->error(400, 'invalid-operation');
            }
        } elseif (!$request->isGet) {
            $response->headers->set('Allow', 'GET, POST');
            return $this->error(405, 'method');
        }

        $topics = (new Query())->select('topic')->from('{{%inkframe_interest}}')
            ->where(['user_id' => $viewer->id])->orderBy('topic')->column();
        $preference = (new Query())->select(['share_interests', 'muted_topics', 'interests_reviewed'])->from('{{%inkframe_discovery_preference}}')
            ->where(['user_id' => $viewer->id])->one();
        $shareInterests = (bool) ($preference['share_interests'] ?? false);
        $muted = empty($preference['muted_topics']) ? [] : explode(',', $preference['muted_topics']);
        $rankingTopics = array_values(array_diff($topics, $muted));
        $state = ['user' => (int) $viewer->id, 'topics' => $topics, 'muted' => $muted,
            'page' => 1, 'people' => [], 'clubs' => [], 'expires' => time() + self::CURSOR_TTL];
        $cursor = $request->isGet ? $request->get('cursor') : null;
        if ($cursor !== null) {
            $state = $this->readCursor($cursor, $state);
            if ($state === null) {
                return $this->error(400, 'invalid-cursor');
            }
        }
        $dismissed = fn($kind) => (new Query())->select('entity_id')->from('{{%inkframe_dismissal}}')
            ->where(['user_id' => $viewer->id, 'kind' => $kind]);
        [$people, $morePeople] = $this->people($viewer, $rankingTopics, $dismissed('people'), $state['people']);
        [$clubs, $moreClubs] = $this->clubs($viewer, $rankingTopics, $dismissed('clubs'), $state['clubs'], $muted);
        $page = $state['page'];
        $next = null;
        if ($page < 4 && ($morePeople || $moreClubs)) {
            $state['page']++;
            $state['people'] = array_merge($state['people'], array_column($people, 'id'));
            $state['clubs'] = array_merge($state['clubs'], array_column($clubs, 'id'));
            $signed = Yii::$app->security->hashData(json_encode($state, JSON_THROW_ON_ERROR),
                Yii::$app->request->cookieValidationKey);
            $next = rtrim(strtr(base64_encode($signed), '+/', '-_'), '=');
        }
        $hiddenCount = (new Query())->from('{{%inkframe_dismissal}}')
            ->where(['user_id' => $viewer->id])->count();
        $trending = $page === 1 ? $this->trending($viewer, $muted) : [];
        return [
            'version' => 1, 'algorithm' => 'discovery-v4', 'hiddenCount' => (int) $hiddenCount,
            'interestsReviewed' => $topics !== [] || (bool) ($preference['interests_reviewed'] ?? false),
            'topics' => DiscoveryRanking::TOPICS, 'selected' => $topics, 'mutedTopics' => $muted, 'shareInterests' => $shareInterests,
            'people' => $people, 'clubs' => $clubs, 'trending' => $trending,
            'page' => $page, 'next' => $next, 'csrf' => $request->getCsrfToken(),
        ];
    }

    private function trending(User $viewer, array $muted): array
    {
        $now = time();
        $candidates = Post::find()->readable()
            ->innerJoin(['club_search' => Space::tableName()], 'club_search.id = space.id')
            ->andWhere([
                'club_search.visibility' => Space::VISIBILITY_ALL,
                'club_search.status' => Space::STATUS_ENABLED,
                'content.state' => Content::STATE_PUBLISHED,
                'content.visibility' => Content::VISIBILITY_PUBLIC,
                'user.status' => User::STATUS_ENABLED,
            ])
            ->andWhere(['between', 'content.created_at', gmdate('Y-m-d H:i:s', $now - 7 * 86400), gmdate('Y-m-d H:i:s', $now)])
            ->andWhere(['not exists', (new Query())->from(['spoiler' => PostSpoiler::TABLE])->where('spoiler.content_id = content.id')])
            ->orderBy(['content.id' => SORT_DESC])->limit(40)->all();
        $ranked = [];
        foreach ($candidates as $candidate) {
            $contentId = (int) $candidate->content->id;
            $post = ReadablePost::find($contentId, $viewer);
            if ($post === null) {
                continue;
            }
            $card = DiscussionCard::fromPost($post, $viewer, SavedController::state((int) $viewer->id, $contentId));
            if ($card['spoiler']) {
                continue;
            }
            $club = $post->content->container;
            $topicText = implode(' ', [$club instanceof Space ? $club->name : '', $card['title'], ...$card['labels']]);
            $isMuted = false;
            foreach ($muted as $mutedKey) {
                $label = DiscoveryRanking::TOPICS[$mutedKey] ?? null;
                if ($label !== null && preg_match('/(?<![\pL\pN])' . preg_quote($label, '/') . '(?![\pL\pN])/iu', $topicText)) {
                    $isMuted = true;
                    break;
                }
            }
            if ($isMuted) {
                continue;
            }
            $replies = (int) Comment::find()->where(['content_id' => $contentId])->count();
            $created = strtotime((string) $post->content->created_at . ' UTC') ?: 0;
            $ageHours = max(1.0, ($now - $created) / 3600.0);
            $velocity = ($card['likes'] * 1.5 + $replies * 2.0 + 1.0) / pow($ageHours + 2.0, 1.2);
            $ranked[] = ['card' => $card, 'score' => $velocity];
        }
        usort($ranked, static fn($a, $b) => ($b['score'] <=> $a['score']) ?: ($b['card']['id'] <=> $a['card']['id']));
        return array_column(array_slice($ranked, 0, 5), 'card');
    }

    private function readCursor($cursor, array $initial): ?array
    {
        if (!is_string($cursor) || strlen($cursor) > 2048 || !preg_match('/^[A-Za-z0-9_-]+$/D', $cursor)) {
            return null;
        }
        $signed = base64_decode(strtr($cursor, '-_', '+/'), true);
        $decoded = $signed === false ? false
            : Yii::$app->security->validateData($signed, Yii::$app->request->cookieValidationKey);
        $state = $decoded === false ? null : json_decode($decoded, true);
        if (!is_array($state) || ($state['user'] ?? null) !== $initial['user']
            || ($state['topics'] ?? null) !== $initial['topics'] || ($state['muted'] ?? null) !== $initial['muted']
            || !is_int($state['expires'] ?? null) || $state['expires'] <= time()
            || !in_array($state['page'] ?? null, [2, 3, 4], true)) {
            return null;
        }
        foreach (['people', 'clubs'] as $kind) {
            if (!is_array($state[$kind] ?? null) || count($state[$kind]) > 24
                || array_filter($state[$kind], static fn($id) => !is_int($id) || $id < 1)) {
                return null;
            }
        }
        return $state;
    }

    private function people(User $viewer, array $topics, Query $dismissed, array $seen): array
    {
        if (!Yii::$app->user->permissionManager->can(new PeopleAccess())
            || Yii::$app->getModule('user')->disableFollow) {
            return [[], false];
        }
        $alreadyFollowing = (new Query())->select('object_id')->from('user_follow')
            ->where(['user_id' => $viewer->id, 'object_model' => User::class]);
        $available = User::find()->available()
            ->andWhere(['<>', 'user.id', $viewer->id])
            ->andWhere(['!=', 'user.visibility', User::VISIBILITY_HIDDEN])
            ->andWhere(['not in', 'user.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'user.contentcontainer_id', $this->blockedBy($viewer)]);
        $eligible = (clone $available)->andWhere(['not in', 'user.id', $dismissed])
            ->andWhere(['not in', 'user.id', $seen])
            ->andWhere(['not in', 'user.id', $alreadyFollowing]);
        $publishers = (new Query())->select('user_id')->from('{{%inkframe_discovery_preference}}')
            ->where(['share_interests' => true]);
        $matches = (new Query())->select(['user_id', 'matches' => 'COUNT(*)'])->from('{{%inkframe_interest}}')
            ->where(['topic' => $topics, 'user_id' => (clone $eligible)->select('user.id')])
            ->andWhere(['user_id' => $publishers])
            ->groupBy('user_id')->orderBy(['matches' => SORT_DESC, 'user_id' => SORT_ASC])->limit(80)->all();

        $paths = [];
        $intermediaries = $viewer->getFollowingQuery(clone $available)
            ->andWhere(['user.visibility' => User::VISIBILITY_ALL])->orderBy(['user.id' => SORT_ASC])->limit(20)->all();
        foreach ($intermediaries as $intermediary) {
            // Discount hubs using all visible public follows, including already-followed people.
            $network = $intermediary->getFollowingQuery(clone $available)
                ->andWhere(['user.visibility' => User::VISIBILITY_ALL])
                ->andWhere(['not in', 'user.id', $intermediary->getBlockedUserIds()])
                ->andWhere(['not in', 'user.contentcontainer_id', $this->blockedBy($intermediary)]);
            $degree = (new Query())->from(['visible_follows' => (clone $network)->select('user.id')->limit(500)])
                ->count();
            $weight = 1 / log(2 + $degree);
            $neighbors = $network->andWhere(['not in', 'user.id', $dismissed])
                ->andWhere(['not in', 'user.id', $seen])
                ->andWhere(['not in', 'user.id', $alreadyFollowing])
                ->select('user.id')->orderBy(['user.id' => SORT_ASC])->limit(50)->column();
            foreach ($neighbors as $id) {
                $paths[$id] = ($paths[$id] ?? 0) + $weight;
            }
        }
        arsort($paths);
        $sharedClubs = $this->sharedClubPeople($viewer, $eligible);
        $ids = array_values(array_unique(array_merge(array_column($matches, 'user_id'),
            array_slice(array_keys($paths), 0, 50), array_keys($sharedClubs))));
        $people = $eligible->andWhere(['user.id' => $ids])->indexBy('id')->all();
        $interests = (new Query())->select(['user_id', 'topic'])->from('{{%inkframe_interest}}')
            ->where(['user_id' => $ids])->andWhere(['user_id' => $publishers])->orderBy('topic')->all();
        $byUser = [];
        foreach ($interests as $row) {
            $byUser[$row['user_id']][] = $row['topic'];
        }
        $results = [];
        foreach ($ids as $id) {
            $person = $people[$id] ?? null;
            if (!ReadablePost::allowsAuthor($person, $viewer) || $person->isFollowedByUser($viewer)) {
                continue;
            }
            $matching = array_values(array_intersect($topics, $byUser[$id] ?? []));
            $affinity = min(1.0, ($paths[$id] ?? 0) / 2);
            $clubFit = $sharedClubs[$id] ?? 0;
            if (!$matching && $affinity <= 0 && $clubFit === 0) {
                continue;
            }
            $components = [
                'interest' => .40 * $this->overlap($topics, $byUser[$id] ?? []),
                'connections' => .35 * $affinity,
                'shared-club' => .10 * $clubFit,
            ];
            $results[] = [
                'id' => (int) $id, 'name' => $person->displayName, 'url' => $person->getUrl(),
                'reason' => $matching ? 'Shares your interest in ' . DiscoveryRanking::TOPICS[$matching[0]]
                    : ($affinity > 0 ? 'Connected through people you follow' : 'Shares a public club with you'),
                'topic' => $matching[0] ?? '', 'score' => array_sum($components),
                'source' => DiscoveryRanking::dominantSource($components),
            ];
        }
        return [DiscoveryRanking::order($results), count($results) > DiscoveryRanking::PAGE_SIZE];
    }

    private function sharedClubPeople(User $viewer, $eligible): array
    {
        $joined = Membership::find()->select('space_id')->where([
            'user_id' => $viewer->id, 'status' => Membership::STATUS_MEMBER,
        ]);
        $spaces = Space::find()->visible()->filterBlockedSpaces()
            ->andWhere(['space.id' => $joined, 'space.visibility' => Space::VISIBILITY_ALL, 'space.status' => Space::STATUS_ENABLED])
            ->orderBy(['space.id' => SORT_ASC])->limit(20)->all();
        $weights = [];
        foreach ($spaces as $space) {
            if ($space->getAdvancedSettings()->hideMembers || !$space->canViewMembers($viewer->id)) {
                continue;
            }
            $members = Membership::find()->where(['space_id' => $space->id, 'status' => Membership::STATUS_MEMBER]);
            $weight = 1 / log(2 + $members->count());
            $roster = $space->getMemberListService()->getAvailableQuery($viewer)
                ->andWhere(['user.id' => (clone $eligible)->select('user.id'), 'user.visibility' => User::VISIBILITY_ALL])
                ->select('user.id')->orderBy(['user.id' => SORT_ASC])->limit(50)->column();
            foreach ($roster as $id) {
                $weights[$id] = min(1.0, ($weights[$id] ?? 0) + $weight);
            }
        }
        arsort($weights);
        return array_slice($weights, 0, 50, true);
    }

    private function clubs(User $viewer, array $topics, Query $dismissed, array $seen, array $muted): array
    {
        if (!Yii::$app->user->permissionManager->can(new SpaceDirectoryAccess())) {
            return [[], false];
        }
        $query = Space::find()->visible()->filterBlockedSpaces()->joinWith('contentContainerRecord')
            ->andWhere(['space.status' => Space::STATUS_ENABLED])
            ->andWhere(['!=', 'space.visibility', Space::VISIBILITY_NONE])
            ->andWhere(['space.join_policy' => [Space::JOIN_POLICY_FREE, Space::JOIN_POLICY_APPLICATION]])
            ->andWhere(['not in', 'space.id', $dismissed])
            ->andWhere(['not in', 'space.id', $seen])
            ->andWhere(['not in', 'space.id', Membership::find()->select('space_id')->where(['user_id' => $viewer->id])]);
        $candidates = [];
        foreach ($topics as $topic) {
            $label = DiscoveryRanking::TOPICS[$topic];
            $topicQuery = clone $query;
            $topicQuery->andWhere(['or', ['like', 'contentcontainer.tags_cached', $label],
                ['like', 'space.name', $label]])->orderBy(['space.id' => SORT_DESC]);
            foreach ($topicQuery->limit(50)->all() as $space) {
                $candidates[$space->id] = $space;
            }
        }
        $clubConnections = $this->connectedClubs($viewer, $query);
        foreach ($clubConnections as $id => $connection) {
            $candidates[$id] = $connection['space'];
        }
        $recent = $this->recentPublicClubPosts($viewer);
        $sample = (clone $recent)
            ->select(['club_id' => 'space.id', 'author_id' => 'content.created_by', 'published' => 'content.created_at'])
            ->andWhere(['space.id' => (clone $query)->select('space.id')])
            ->orderBy(['content.created_at' => SORT_DESC, 'content.id' => SORT_DESC])->limit(2048);
        $activeIds = (new Query())->from(['recent_posts' => $sample])->select('club_id')
            ->groupBy('club_id')->orderBy(new Expression('COUNT(DISTINCT author_id) DESC, MAX(published) DESC, club_id DESC'))
            ->limit(50)->column();
        foreach ((clone $query)->andWhere(['space.id' => $activeIds])->all() as $space) {
            $candidates[$space->id] = $space;
        }

        $now = gmdate('Y-m-d H:i:s');
        $recentContributors = $recent
            ->select(['club_id' => 'space.id', 'last_post' => 'MAX(content.created_at)'])
            ->andWhere(['space.id' => array_keys($candidates)])
            ->groupBy(['space.id', 'content.created_by']);
        $activity = (new Query())->from(['contributors' => $recentContributors])
            ->select(['club_id', 'activity' => new Expression(
                'SUM(POW(0.5, GREATEST(0, TIMESTAMPDIFF(HOUR, last_post, :rankingTime)) / 168.0))',
                [':rankingTime' => $now],
            )])
            ->groupBy('club_id')->indexBy('club_id')->all();
        $openRosters = [];
        foreach ($candidates as $space) {
            if ((int) $space->visibility === Space::VISIBILITY_ALL
                && !$space->getAdvancedSettings()->hideMembers && $space->canViewMembers($viewer->id)) {
                $openRosters[] = $space->id;
            }
        }
        $sizes = (new Query())->from(['membership' => 'space_membership'])
            ->innerJoin('user', 'user.id = membership.user_id')
            ->select(['space_id' => 'membership.space_id', 'total' => 'COUNT(DISTINCT membership.user_id)'])
            ->where(['membership.space_id' => $openRosters, 'membership.status' => Membership::STATUS_MEMBER,
                'user.status' => User::STATUS_ENABLED, 'user.visibility' => User::VISIBILITY_ALL])
            ->andWhere(['not in', 'user.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'user.contentcontainer_id', $this->blockedBy($viewer)])
            ->groupBy('membership.space_id')->indexBy('space_id')->all();
        $results = [];
        foreach ($candidates as $space) {
            $state = MembershipController::state($space);
            if ($space->getMembership() !== null || (!$state['canJoin'] && !$state['canApply'])) {
                continue;
            }
            $tags = array_map('mb_strtolower', $space->getTags());
            $clubTopics = [];
            foreach (DiscoveryRanking::TOPICS as $key => $label) {
                if (in_array(mb_strtolower($label), $tags, true)
                    || preg_match('/(?<![\pL\pN])' . preg_quote($label, '/') . '(?![\pL\pN])/iu', $space->name)) {
                    $clubTopics[] = $key;
                }
            }
            if (array_intersect($muted, $clubTopics)) {
                continue;
            }
            $matching = array_values(array_intersect($topics, $clubTopics));
            $topic = $matching[0] ?? ($clubTopics[0] ?? '');
            $connections = $clubConnections[$space->id]['count'] ?? 0;
            $contribution = (float) ($activity[$space->id]['activity'] ?? 0);
            $recentlyActive = $contribution >= .5;
            if ($matching === [] && $connections === 0 && !$recentlyActive) {
                continue;
            }
            $visibleSize = (int) ($sizes[$space->id]['total'] ?? 0);
            $isSmall = $visibleSize >= 1 && $visibleSize <= 20 && $recentlyActive
                && ($matching !== [] || $connections > 0);
            $components = [
                'interest' => .40 * $this->overlap($topics, $clubTopics),
                'connections' => .25 * min(1.0, $connections / 3),
                'public-activity' => .15 * min(1.0, log1p($contribution) / log(6)),
            ];
            $results[] = [
                'id' => (int) $space->id, 'name' => $space->name, 'url' => $space->getUrl(),
                'description' => $space->description ?? '',
                'action' => $state['canJoin'] ? 'Join' : 'Request to join',
                'reason' => $matching ? 'Matches your interest in ' . DiscoveryRanking::TOPICS[$topic]
                    : ($connections > 0 ? 'People you follow are members' : 'Recently active discussion'),
                'topic' => $topic, 'score' => array_sum($components),
                'source' => DiscoveryRanking::dominantSource($components),
                'explore' => $isSmall,
            ];
        }
        return [DiscoveryRanking::order($results, true), count($results) > DiscoveryRanking::PAGE_SIZE];
    }

    private function recentPublicClubPosts(User $viewer): ActiveQueryContent
    {
        return Post::find()->readable()
            ->andWhere([
                'content.visibility' => Content::VISIBILITY_PUBLIC,
                'content.state' => Content::STATE_PUBLISHED,
                'user.status' => User::STATUS_ENABLED,
            ])
            ->andWhere(['not in', 'user.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'user.contentcontainer_id', $this->blockedBy($viewer)])
            ->andWhere(['>=', 'content.created_at', gmdate('Y-m-d H:i:s', time() - 30 * 86400)]);
    }

    private function connectedClubs(User $viewer, $eligibleClubs): array
    {
        $ids = $viewer->getFollowingQuery(User::find()->available())
            ->andWhere(['user.visibility' => User::VISIBILITY_ALL])
            ->andWhere(['not in', 'user.id', $viewer->getBlockedUserIds()])
            ->andWhere(['not in', 'user.contentcontainer_id', $this->blockedBy($viewer)])
            ->select('user.id')->orderBy(['user.id' => SORT_ASC])->limit(25)->column();
        if ($ids === []) {
            return [];
        }
        $counts = (new Query())->select(['space_id', 'total' => 'COUNT(DISTINCT user_id)'])->from('space_membership')
            ->where(['user_id' => $ids, 'status' => Membership::STATUS_MEMBER])
            ->andWhere(['space_id' => (clone $eligibleClubs)->select('space.id')
                ->andWhere(['space.visibility' => Space::VISIBILITY_ALL])])
            ->groupBy('space_id')->orderBy(['total' => SORT_DESC, 'space_id' => SORT_ASC])->limit(50)->all();
        $spaces = (clone $eligibleClubs)->andWhere(['space.id' => array_column($counts, 'space_id')])->indexBy('id')->all();
        $result = [];
        foreach ($counts as $row) {
            $space = $spaces[$row['space_id']] ?? null;
            if ($space === null || $space->getAdvancedSettings()->hideMembers || !$space->canViewMembers($viewer->id)) {
                continue;
            }
            $result[$space->id] = ['space' => $space, 'count' => (int) $row['total']];
        }
        return $result;
    }

    private function blockedBy(User $viewer): Query
    {
        return (new Query())->select('contentcontainer_id')->from('contentcontainer_blocked_users')
            ->where(['user_id' => $viewer->id]);
    }

    private function overlap(array $viewer, array $candidate): float
    {
        $shared = count(array_intersect($viewer, $candidate));
        return $shared === 0 ? 0.0 : ($shared / sqrt(count($viewer) * count($candidate))) * min(1, $shared / 2);
    }

    private function error(int $status, string $error): array
    {
        Yii::$app->response->statusCode = $status;
        return ['error' => $error];
    }
}
