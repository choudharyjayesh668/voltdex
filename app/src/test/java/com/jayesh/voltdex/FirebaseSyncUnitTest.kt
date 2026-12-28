package com.jayesh.voltdex

import android.content.Context
import android.content.ContextWrapper
import com.jayesh.voltdex.data.sync.CatalogueUpdateMessageParser
import com.jayesh.voltdex.data.sync.CoalescedWorkerOutcome
import com.jayesh.voltdex.data.sync.FcmSubscriptionResult
import com.jayesh.voltdex.data.sync.FcmTopicSubscriptionManager
import com.jayesh.voltdex.data.sync.FcmTopics
import com.jayesh.voltdex.data.sync.FirebaseMessagingClient
import com.jayesh.voltdex.data.sync.FirebaseSyncManager
import com.jayesh.voltdex.data.sync.FirebaseSyncStatus
import com.jayesh.voltdex.data.sync.PendingSyncHint
import com.jayesh.voltdex.data.sync.PendingSyncHintStore
import com.jayesh.voltdex.data.sync.SubscriptionState
import com.jayesh.voltdex.data.sync.SubscriptionStateStore
import com.jayesh.voltdex.data.sync.SyncHintCoordinator
import com.jayesh.voltdex.data.sync.SyncResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseSyncUnitTest {

    // ------------------------------------------------------------------
    // CatalogueUpdateMessageParser tests
    // ------------------------------------------------------------------

    @Test
    fun parserAcceptsValidMessageContract() {
        val result = CatalogueUpdateMessageParser.parse(
            mapOf(
                "type" to "catalogue_updated",
                "catalogueVersion" to "17",
                "schemaVersion" to "1"
            )
        )
        assertEquals(
            CatalogueUpdateMessageParser.Result.Valid(catalogueVersion = 17L, schemaVersion = 1),
            result
        )
    }

    @Test
    fun parserAcceptsZeroAndLongMaxVersion() {
        assertEquals(
            CatalogueUpdateMessageParser.Result.Valid(0L, 1),
            CatalogueUpdateMessageParser.parse(
                mapOf("type" to "catalogue_updated", "catalogueVersion" to "0", "schemaVersion" to "1")
            )
        )
        assertEquals(
            CatalogueUpdateMessageParser.Result.Valid(Long.MAX_VALUE, 1),
            CatalogueUpdateMessageParser.parse(
                mapOf(
                    "type" to "catalogue_updated",
                    "catalogueVersion" to Long.MAX_VALUE.toString(),
                    "schemaVersion" to "1"
                )
            )
        )
    }

    @Test
    fun parserRejectsUnknownTypeAndUnsupportedSchemaVersion() {
        assertTrue(
            CatalogueUpdateMessageParser.parse(
                mapOf("type" to "price_drop", "catalogueVersion" to "17", "schemaVersion" to "1")
            ) is CatalogueUpdateMessageParser.Result.Rejected
        )
        for (schema in listOf("0", "2", "-1", "01", "1 ", "+1", "abc", "999999999999")) {
            assertTrue(
                "Expected rejection for schemaVersion=$schema",
                CatalogueUpdateMessageParser.parse(
                    mapOf("type" to "catalogue_updated", "catalogueVersion" to "17", "schemaVersion" to schema)
                ) is CatalogueUpdateMessageParser.Result.Rejected
            )
        }
    }

    @Test
    fun parserRejectsMalformedNegativeOverflowingAndMissingFields() {
        assertTrue(CatalogueUpdateMessageParser.parse(emptyMap()) is CatalogueUpdateMessageParser.Result.Rejected)
        assertTrue(
            CatalogueUpdateMessageParser.parse(
                mapOf("type" to "catalogue_updated", "catalogueVersion" to "17")
            ) is CatalogueUpdateMessageParser.Result.Rejected
        )
        assertTrue(
            CatalogueUpdateMessageParser.parse(
                mapOf("type" to "catalogue_updated", "schemaVersion" to "1")
            ) is CatalogueUpdateMessageParser.Result.Rejected
        )
        assertTrue(
            CatalogueUpdateMessageParser.parse(
                mapOf("catalogueVersion" to "17", "schemaVersion" to "1")
            ) is CatalogueUpdateMessageParser.Result.Rejected
        )
        for (version in listOf("", " ", "-1", "-17", "+17", "01", "17.5", "17 ", " 17", "abc", "9223372036854775808")) {
            assertTrue(
                "Expected rejection for catalogueVersion='$version'",
                CatalogueUpdateMessageParser.parse(
                    mapOf("type" to "catalogue_updated", "catalogueVersion" to version, "schemaVersion" to "1")
                ) is CatalogueUpdateMessageParser.Result.Rejected
            )
        }
    }

    @Test
    fun parserRejectsUnexpectedKeysToPreventPayloadInjection() {
        val forbiddenKeys = listOf(
            "price" to "100.00",
            "priceInr" to "100.00",
            "excelUrl" to "https://example.com/list.xlsx",
            "backendUrl" to "https://evil.example.com/",
            "token" to "secret",
            "command" to "wipe_db",
            "title" to "Promo!"
        )
        for ((key, value) in forbiddenKeys) {
            val payload = mapOf(
                "type" to "catalogue_updated",
                "catalogueVersion" to "17",
                "schemaVersion" to "1",
                key to value
            )
            assertTrue(
                "Expected rejection for unexpected key '$key'",
                CatalogueUpdateMessageParser.parse(payload) is CatalogueUpdateMessageParser.Result.Rejected
            )
        }
    }

    // ------------------------------------------------------------------
    // SyncHintCoordinator tests
    // ------------------------------------------------------------------

    @Test
    fun coordinatorIgnoresDuplicateAndOutdatedHints() {
        val store = InMemoryPendingSyncHintStore()
        var enqueued = 0
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { 17L },
            enqueueOneTimeSync = { enqueued++ },
            scheduleFollowUpSync = {}
        )

        assertFalse(coordinator.onVersionHint(-1L))
        assertFalse(coordinator.onVersionHint(16L))
        assertFalse(coordinator.onVersionHint(17L))
        assertEquals(0, enqueued)
        assertNull(store.read().versionHint)
    }

    @Test
    fun coordinatorCoalescesRapidAndOutOfOrderUpdatesToHighestVersion() {
        val store = InMemoryPendingSyncHintStore()
        var enqueued = 0
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { 10L },
            enqueueOneTimeSync = { enqueued++ },
            scheduleFollowUpSync = {}
        )

        assertTrue(coordinator.onVersionHint(17L))
        assertTrue(coordinator.onVersionHint(15L))
        assertTrue(coordinator.onVersionHint(20L))
        assertTrue(coordinator.onVersionHint(18L))

        assertEquals(20L, store.read().versionHint)
        assertEquals(4, enqueued)
    }

    @Test
    fun coordinatorDoesNotDropUpdateArrivingDuringActiveSync() = runTest {
        val store = InMemoryPendingSyncHintStore()
        var localVersion = 10L
        var syncCalls = 0
        var followUps = 0
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { localVersion },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = { followUps++ }
        )

        coordinator.onVersionHint(17L)

        val outcome = coordinator.runCoalescedSync(runAttemptCount = 0) {
            syncCalls++
            if (syncCalls == 1) {
                // Simulate FCM hint for v18 arriving while v17 sync is in progress.
                coordinator.onVersionHint(18L)
                localVersion = 17L
                SyncResult.IncrementalSyncComplete(fromVersion = 10L, toVersion = 17L, appliedCount = 5)
            } else {
                localVersion = 18L
                SyncResult.IncrementalSyncComplete(fromVersion = 17L, toVersion = 18L, appliedCount = 2)
            }
        }

        assertEquals(CoalescedWorkerOutcome.SUCCESS, outcome)
        assertEquals(2, syncCalls)
        assertEquals(0, followUps)
        assertFalse(store.read().hasPendingWork)
    }

    @Test
    fun coordinatorSchedulesFollowUpWhenMaxCoalescedPassesReached() = runTest {
        val store = InMemoryPendingSyncHintStore()
        var followUps = 0
        var version = 10L
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { version },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = { followUps++ },
            maxCoalescedPasses = 2
        )

        coordinator.onVersionHint(11L)

        val outcome = coordinator.runCoalescedSync(runAttemptCount = 0) {
            version++
            coordinator.onVersionHint(version + 1L)
            SyncResult.IncrementalSyncComplete(fromVersion = version - 1L, toVersion = version, appliedCount = 1)
        }

        assertEquals(CoalescedWorkerOutcome.SUCCESS, outcome)
        assertEquals(1, followUps)
        assertEquals(13L, store.read().versionHint)
    }

    @Test
    fun coordinatorBoundsRetriesForInvalidFutureVersionHint() = runTest {
        val store = InMemoryPendingSyncHintStore()
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { 17L },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {},
            maxFutureHintAttempts = 2
        )

        coordinator.onVersionHint(999L)

        // First check: backend still at v17 -> retry once.
        assertEquals(
            CoalescedWorkerOutcome.RETRY,
            coordinator.runCoalescedSync(runAttemptCount = 0) { SyncResult.UpToDate(17L) }
        )
        assertEquals(1, store.read().futureHintAttempts)

        // Duplicate invalid future hint must NOT reset attempt counter.
        coordinator.onVersionHint(999L)
        assertEquals(1, store.read().futureHintAttempts)

        // Second check: backend still at v17 -> stop retrying and clear hint.
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            coordinator.runCoalescedSync(runAttemptCount = 1) { SyncResult.UpToDate(17L) }
        )
        assertFalse(store.read().hasPendingWork)
    }

    @Test
    fun coordinatorPreservesHintAcrossOfflineAlreadyRunningAndRestart() = runTest {
        val persistentStore = InMemoryPendingSyncHintStore()
        val coordinatorBeforeRestart = SyncHintCoordinator(
            store = persistentStore,
            knownLocalVersion = { null },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {},
            maxWorkerRetries = 2
        )

        coordinatorBeforeRestart.onVersionHint(17L)

        // AlreadyRunning must preserve hint and ask WorkManager to retry.
        assertEquals(
            CoalescedWorkerOutcome.RETRY,
            coordinatorBeforeRestart.runCoalescedSync(runAttemptCount = 0) { SyncResult.AlreadyRunning }
        )
        assertEquals(17L, persistentStore.read().versionHint)

        // Offline failure past retry limit must still preserve durable hint for reconnect.
        assertEquals(
            CoalescedWorkerOutcome.FAILURE,
            coordinatorBeforeRestart.runCoalescedSync(runAttemptCount = 2) { SyncResult.Offline("no network") }
        )
        assertEquals(17L, persistentStore.read().versionHint)

        // Simulate process restart with new coordinator sharing the same persisted store.
        val coordinatorAfterRestart = SyncHintCoordinator(
            store = persistentStore,
            knownLocalVersion = { 10L },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {}
        )
        assertTrue(coordinatorAfterRestart.hasPendingWork())
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            coordinatorAfterRestart.runCoalescedSync(runAttemptCount = 0) {
                SyncResult.IncrementalSyncComplete(10L, 17L, 3)
            }
        )
        assertFalse(coordinatorAfterRestart.hasPendingWork())
    }

    @Test
    fun coordinatorHandlesDeletedMessagesAndExternalSyncCompletion() = runTest {
        val store = InMemoryPendingSyncHintStore()
        var nowMs = 1_000L
        var enqueued = 0
        var followUps = 0
        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { 10L },
            enqueueOneTimeSync = { enqueued++ },
            scheduleFollowUpSync = { followUps++ },
            clockMs = { nowMs }
        )

        coordinator.onMessagesDeleted()
        assertTrue(store.read().forceSync)
        assertEquals(1, enqueued)

        // External sync runs while another deleted-messages event arrives mid-sync.
        val snap = coordinator.captureSnapshot()
        coordinator.onMessagesDeleted()
        coordinator.onExternalSyncResult(snap, SyncResult.UpToDate(10L))
        assertTrue(store.read().forceSync)
        assertEquals(3, enqueued)

        // Worker drains remaining forceSync cleanly.
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            coordinator.runCoalescedSync(runAttemptCount = 0) { SyncResult.UpToDate(10L) }
        )
        assertFalse(store.read().forceSync)

        // Advance past the worker exit guard window; external sync clears satisfied hint.
        nowMs += SyncHintCoordinator.EXIT_GUARD_WINDOW_MS + 1L
        val beforeEnqueue = enqueued
        coordinator.onVersionHint(12L)
        val snap2 = coordinator.captureSnapshot()
        coordinator.onExternalSyncResult(
            snap2,
            SyncResult.IncrementalSyncComplete(fromVersion = 10L, toVersion = 12L, appliedCount = 4)
        )
        assertFalse(store.read().hasPendingWork)
        assertEquals(beforeEnqueue + 1, enqueued)
        assertEquals(0, followUps)
    }

    // ------------------------------------------------------------------
    // FcmTopics & FcmTopicSubscriptionManager tests
    // ------------------------------------------------------------------

    @Test
    fun fcmTopicsStrictlyIsolateDebugAndRelease() {
        assertEquals("voltdex-catalogue-dev-v1", FcmTopics.resolve(isDebugBuild = true))
        assertEquals("voltdex-catalogue-v1", FcmTopics.resolve(isDebugBuild = false))
    }

    @Test
    fun topicSubscriptionIsIdempotentHandlesRefreshAndRetriesTransientFailures() = runTest {
        val store = InMemorySubscriptionStateStore()
        var subscribeCalls = 0
        var failRemaining = 1
        val subscribedTopics = mutableListOf<String>()
        val unsubscribedTopics = mutableListOf<String>()

        val client = object : FirebaseMessagingClient {
            var available = true
            override fun isAvailable(): Boolean = available
            override suspend fun subscribeToTopic(topic: String): Boolean {
                subscribeCalls++
                if (failRemaining > 0) {
                    failRemaining--
                    return false
                }
                subscribedTopics.add(topic)
                return true
            }

            override suspend fun unsubscribeFromTopic(topic: String): Boolean {
                unsubscribedTopics.add(topic)
                return true
            }
        }

        val manager = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = store,
            maxAttempts = 3,
            retryDelayMs = { 0L }
        )

        // Transient failure retries and succeeds.
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, manager.ensureSubscribed())
        assertEquals(2, subscribeCalls)
        assertEquals(listOf(FcmTopics.DEVELOPMENT), subscribedTopics)

        // Second call is idempotent (no duplicate subscribe).
        assertEquals(FcmSubscriptionResult.ALREADY_SUBSCRIBED, manager.ensureSubscribed())
        assertEquals(2, subscribeCalls)

        // Token refresh forces re-subscription without storing any token value.
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, manager.onTokenRefreshed())
        assertEquals(3, subscribeCalls)

        // Unavailable Play Services fails gracefully without calling subscribe.
        client.available = false
        assertEquals(FcmSubscriptionResult.UNAVAILABLE, manager.onTokenRefreshed())
        assertEquals(3, subscribeCalls)

        // Switching from prod to dev unsubscribes stale topic first.
        client.available = true
        store.write(
            SubscriptionState(
                subscribedTopic = FcmTopics.PRODUCTION,
                tokenGeneration = 5L,
                subscribedTokenGeneration = 5L
            )
        )
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, manager.ensureSubscribed())
        assertEquals(listOf(FcmTopics.PRODUCTION), unsubscribedTopics)
        assertEquals(FcmTopics.DEVELOPMENT, store.read().subscribedTopic)
    }

    // ------------------------------------------------------------------
    // FirebaseSyncManager optional config / init failure tests
    // ------------------------------------------------------------------

    @Test
    fun firebaseSyncManagerSafelyDisablesWhenUnconfigured() = runTest {
        var initCalls = 0
        val manager = FirebaseSyncManager(
            context = StubContext(),
            isConfigured = false,
            targetTopic = FcmTopics.DEVELOPMENT,
            stateStore = InMemorySubscriptionStateStore(),
            initializer = {
                initCalls++
                FirebaseSyncManager.FirebaseInitOutcome.READY
            },
            messagingClientFactory = { error("Must not create messaging client when disabled") }
        )

        assertFalse(manager.initializeIfConfigured())
        assertEquals(FirebaseSyncStatus.DISABLED, manager.status)
        assertEquals(FcmSubscriptionResult.UNAVAILABLE, manager.ensureSubscribed())
        assertEquals(0, initCalls)
    }

    @Test
    fun firebaseSyncManagerHandlesInitFailureOnceWithoutCrashing() = runTest {
        var initCalls = 0
        val manager = FirebaseSyncManager(
            context = StubContext(),
            isConfigured = true,
            targetTopic = FcmTopics.DEVELOPMENT,
            stateStore = InMemorySubscriptionStateStore(),
            initializer = {
                initCalls++
                throw IllegalStateException("corrupted firebase config")
            },
            messagingClientFactory = { error("Must not create messaging client on init failure") }
        )

        assertFalse(manager.initializeIfConfigured())
        assertEquals(FirebaseSyncStatus.INIT_FAILED, manager.status)
        // Repeated calls must not retry failed initialization.
        assertFalse(manager.initializeIfConfigured())
        assertEquals(1, initCalls)
    }

    @Test
    fun failedUnsubscriptionPreservesCleanupStateAcrossRestartAndTokenRefresh() = runTest {
        val store = InMemorySubscriptionStateStore()
        // Device previously subscribed to production topic before switching to development.
        store.write(
            SubscriptionState(
                subscribedTopic = FcmTopics.PRODUCTION,
                tokenGeneration = 1L,
                subscribedTokenGeneration = 1L
            )
        )

        var unsubscribeFailures = 4
        var unsubscribeCalls = 0
        val subscribedTopics = mutableListOf<String>()

        val client = object : FirebaseMessagingClient {
            override fun isAvailable(): Boolean = true
            override suspend fun subscribeToTopic(topic: String): Boolean {
                subscribedTopics.add(topic)
                return true
            }

            override suspend fun unsubscribeFromTopic(topic: String): Boolean {
                assertEquals(FcmTopics.PRODUCTION, topic)
                unsubscribeCalls++
                if (unsubscribeFailures > 0) {
                    unsubscribeFailures--
                    return false
                }
                return true
            }
        }

        val managerBeforeRestart = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = store,
            maxAttempts = 2,
            retryDelayMs = { 0L }
        )

        // First attempt exhausts retries while unsubscribing -> fails WITHOUT subscribing to dev.
        assertEquals(FcmSubscriptionResult.FAILED, managerBeforeRestart.ensureSubscribed())
        assertEquals(2, unsubscribeCalls)
        assertTrue(subscribedTopics.isEmpty())
        assertEquals(FcmTopics.PRODUCTION, store.read().pendingUnsubscribeTopic)
        assertEquals(FcmTopics.PRODUCTION, store.read().subscribedTopic)

        // Process restart simulation: new manager reads persisted pendingUnsubscribeTopic.
        val managerAfterRestart = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = store,
            maxAttempts = 2,
            retryDelayMs = { 0L }
        )

        // Token refresh while cleanup is pending must keep cleanup marker and still refuse dual-sub.
        assertEquals(FcmSubscriptionResult.FAILED, managerAfterRestart.onTokenRefreshed())
        assertEquals(4, unsubscribeCalls)
        assertTrue(subscribedTopics.isEmpty())
        assertEquals(FcmTopics.PRODUCTION, store.read().pendingUnsubscribeTopic)
        assertEquals(2L, store.read().tokenGeneration)

        // Subsequent recovery: unsubscribe succeeds, cleanup clears, dev subscription succeeds.
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, managerAfterRestart.ensureSubscribed())
        assertEquals(5, unsubscribeCalls)
        assertEquals(listOf(FcmTopics.DEVELOPMENT), subscribedTopics)
        assertNull(store.read().pendingUnsubscribeTopic)
        assertEquals(FcmTopics.DEVELOPMENT, store.read().subscribedTopic)
        assertEquals(2L, store.read().subscribedTokenGeneration)

        // Further calls are idempotent.
        assertEquals(FcmSubscriptionResult.ALREADY_SUBSCRIBED, managerAfterRestart.ensureSubscribed())
        assertEquals(5, unsubscribeCalls)
        assertEquals(1, subscribedTopics.size)
    }

    @Test
    fun pendingUnsubscribeIsStillRetriedEvenWhenTargetTopicAlreadySubscribed() = runTest {
        val store = InMemorySubscriptionStateStore()
        store.write(
            SubscriptionState(
                subscribedTopic = FcmTopics.DEVELOPMENT,
                tokenGeneration = 3L,
                subscribedTokenGeneration = 3L,
                pendingUnsubscribeTopic = FcmTopics.PRODUCTION
            )
        )
        val unsubscribed = mutableListOf<String>()
        var subscribeCalls = 0
        val client = object : FirebaseMessagingClient {
            override fun isAvailable(): Boolean = true
            override suspend fun subscribeToTopic(topic: String): Boolean {
                subscribeCalls++
                return true
            }

            override suspend fun unsubscribeFromTopic(topic: String): Boolean {
                unsubscribed.add(topic)
                return true
            }
        }

        val manager = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = store,
            retryDelayMs = { 0L }
        )

        assertEquals(FcmSubscriptionResult.ALREADY_SUBSCRIBED, manager.ensureSubscribed())
        assertEquals(listOf(FcmTopics.PRODUCTION), unsubscribed)
        assertEquals(0, subscribeCalls)
        assertNull(store.read().pendingUnsubscribeTopic)
    }

    @Test(expected = CancellationException::class)
    fun topicSubscriptionRethrowsCancellationException() = runTest {
        val client = object : FirebaseMessagingClient {
            override fun isAvailable(): Boolean = true
            override suspend fun subscribeToTopic(topic: String): Boolean {
                throw CancellationException("cancelled")
            }

            override suspend fun unsubscribeFromTopic(topic: String): Boolean = true
        }
        val manager = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = InMemorySubscriptionStateStore(),
            retryDelayMs = { 0L }
        )
        manager.ensureSubscribed()
    }

    @Test
    fun temporaryPlayServicesFailureRecoversLaterInSameProcess() = runTest {
        var initCalls = 0
        var subscribeCalls = 0
        val client = object : FirebaseMessagingClient {
            override fun isAvailable(): Boolean = true
            override suspend fun subscribeToTopic(topic: String): Boolean {
                subscribeCalls++
                return true
            }

            override suspend fun unsubscribeFromTopic(topic: String): Boolean = true
        }

        val manager = FirebaseSyncManager(
            context = StubContext(),
            isConfigured = true,
            targetTopic = FcmTopics.DEVELOPMENT,
            stateStore = InMemorySubscriptionStateStore(),
            initializer = {
                initCalls++
                if (initCalls == 1) {
                    FirebaseSyncManager.FirebaseInitOutcome.PLAY_SERVICES_UNAVAILABLE
                } else {
                    FirebaseSyncManager.FirebaseInitOutcome.READY
                }
            },
            messagingClientFactory = { client }
        )

        // Temporary Play Services unavailability must not permanently disable Firebase.
        assertFalse(manager.initializeIfConfigured())
        assertEquals(FirebaseSyncStatus.UNAVAILABLE_PLAY_SERVICES, manager.status)
        assertEquals(1, initCalls)

        // Once Play Services recovers, initialization and subscription succeed cleanly.
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, manager.ensureSubscribed())
        assertEquals(FirebaseSyncStatus.SUBSCRIBED, manager.status)
        assertEquals(2, initCalls)
        assertEquals(1, subscribeCalls)
    }

    @Test
    fun exitWindowSchedulesSingleFollowUpWithoutUnboundedQueue() = runTest {
        val store = InMemoryPendingSyncHintStore()
        var nowMs = 10_000L
        var keepEnqueues = 0
        var followUpEnqueues = 0

        val coordinator = SyncHintCoordinator(
            store = store,
            knownLocalVersion = { 10L },
            enqueueOneTimeSync = { keepEnqueues++ },
            scheduleFollowUpSync = { followUpEnqueues++ },
            clockMs = { nowMs }
        )

        coordinator.onVersionHint(11L)
        assertEquals(1, keepEnqueues)
        assertEquals(0, followUpEnqueues)

        // Worker completes v11 cleanly.
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            coordinator.runCoalescedSync(runAttemptCount = 0) {
                SyncResult.IncrementalSyncComplete(fromVersion = 10L, toVersion = 11L, appliedCount = 1)
            }
        )
        assertFalse(store.read().hasPendingWork)

        // Rapid hints arriving within the exit guard window (while WorkManager may still be
        // transitioning out of RUNNING) append exactly ONE follow-up and coalesce to v15.
        nowMs += 50L
        coordinator.onVersionHint(12L)
        coordinator.onVersionHint(13L)
        coordinator.onVersionHint(15L)
        coordinator.onVersionHint(14L)
        assertEquals(1, keepEnqueues)
        assertEquals(1, followUpEnqueues)
        assertEquals(15L, store.read().versionHint)

        // Once the follow-up worker runs and completes, it clears the coalesced hint.
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            coordinator.runCoalescedSync(runAttemptCount = 0) {
                SyncResult.IncrementalSyncComplete(fromVersion = 11L, toVersion = 15L, appliedCount = 4)
            }
        )
        assertFalse(store.read().hasPendingWork)

        // After the exit guard window passes, a normal idle hint uses KEEP again.
        nowMs += SyncHintCoordinator.EXIT_GUARD_WINDOW_MS + 1L
        coordinator.onVersionHint(16L)
        assertEquals(2, keepEnqueues)
        assertEquals(1, followUpEnqueues)
    }

    @Test
    fun interruptedCleanupThenSwitchBackToOriginalTopicReconfirmsMembership() = runTest {
        val store = InMemorySubscriptionStateStore()
        // Initial subscription to production topic.
        store.write(
            SubscriptionState(
                subscribedTopic = FcmTopics.PRODUCTION,
                tokenGeneration = 1L,
                subscribedTokenGeneration = 1L
            )
        )

        val subscribed = mutableListOf<String>()
        val client = object : FirebaseMessagingClient {
            override fun isAvailable(): Boolean = true
            override suspend fun subscribeToTopic(topic: String): Boolean {
                subscribed.add(topic)
                return true
            }

            // Simulate failed/interrupted unsubscribe (server state now uncertain).
            override suspend fun unsubscribeFromTopic(topic: String): Boolean = false
        }

        val devManager = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.DEVELOPMENT,
            messagingClient = client,
            stateStore = store,
            maxAttempts = 1,
            retryDelayMs = { 0L }
        )
        assertEquals(FcmSubscriptionResult.FAILED, devManager.ensureSubscribed())
        assertEquals(FcmTopics.PRODUCTION, store.read().pendingUnsubscribeTopic)

        // Switch back to production: must NOT report ALREADY_SUBSCRIBED before re-confirming.
        val prodManager = FcmTopicSubscriptionManager(
            targetTopic = FcmTopics.PRODUCTION,
            messagingClient = client,
            stateStore = store,
            maxAttempts = 1,
            retryDelayMs = { 0L }
        )
        assertEquals(FcmSubscriptionResult.SUBSCRIBED, prodManager.ensureSubscribed())
        assertEquals(listOf(FcmTopics.PRODUCTION), subscribed)
        assertNull(store.read().pendingUnsubscribeTopic)
        assertEquals(FcmTopics.PRODUCTION, store.read().subscribedTopic)

        // After confirmation succeeds, subsequent calls are idempotent.
        assertEquals(FcmSubscriptionResult.ALREADY_SUBSCRIBED, prodManager.ensureSubscribed())
        assertEquals(1, subscribed.size)
    }

    private class InMemoryPendingSyncHintStore : PendingSyncHintStore {
        private var state = PendingSyncHint()
        override fun read(): PendingSyncHint = state
        override fun write(hint: PendingSyncHint) {
            state = hint
        }
    }

    private class InMemorySubscriptionStateStore : SubscriptionStateStore {
        private var state = SubscriptionState()
        override fun read(): SubscriptionState = state
        override fun write(state: SubscriptionState) {
            this.state = state
        }
    }

    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }
}
