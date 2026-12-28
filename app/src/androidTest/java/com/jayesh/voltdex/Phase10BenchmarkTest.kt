package com.jayesh.voltdex

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.remote.VoltDexNetworkFactory
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.sync.CatalogueSyncEngine
import com.jayesh.voltdex.data.sync.SyncResult
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis

/**
 * Controlled emulator benchmark for Phase 10 / 10.1 synchronization & FTS4 search latency.
 * Includes a JIT/SQLite warmup pass and 3 interleaved A/B rounds at 10,000 products
 * (with vs without image metadata) using identical datasets, queries, and warmups.
 */
@RunWith(AndroidJUnit4::class)
class Phase10BenchmarkTest {

    private data class BenchResult(
        val totalProducts: Int,
        val withImages: Boolean,
        val initialSyncMs: Long,
        val initialRequests: Int,
        val incSyncMs: Long,
        val incRequests: Int,
        val preMedianMs: Long,
        val preP95Ms: Long,
        val postMedianMs: Long,
        val postP95Ms: Long,
        val postMinMs: Long,
        val postMaxMs: Long,
        val dbSizeMb: Double,
        val heapAfterMb: Long
    ) {
        fun format(label: String): String =
            "$label | n=$totalProducts withImages=$withImages | " +
                "initialSync=${initialSyncMs}ms (${initialRequests} reqs) | " +
                "incSync100=${incSyncMs}ms (${incRequests} reqs) | " +
                "searchPre(med=${preMedianMs}ms, p95=${preP95Ms}ms) | " +
                "searchPost(med=${postMedianMs}ms, p95=${postP95Ms}ms, min=${postMinMs}ms, max=${postMaxMs}ms) | " +
                "dbSize=${"%.2f".format(dbSizeMb)}MB | heapAfter=${heapAfterMb}MB"
    }

    @Test
    fun benchmarksSyncAndSearchWithControlledImageComparison() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val report = StringBuilder("\n=== PHASE 10.1 EMULATOR BENCHMARK ===\n")

            // Untimed JIT + SQLite + OkHttp warmup
            runDatasetBenchmark(context, totalProducts = 500, withImages = true)

            // Scale curve
            report.appendLine(runDatasetBenchmark(context, 1_000, withImages = true).format("scale"))
            report.appendLine(runDatasetBenchmark(context, 50_000, withImages = true).format("scale"))

            // Controlled interleaved A/B comparison at 10,000 products (3 rounds each)
            val withImgRounds = ArrayList<BenchResult>(3)
            val withoutImgRounds = ArrayList<BenchResult>(3)
            repeat(3) { round ->
                val withImg = runDatasetBenchmark(context, 10_000, withImages = true)
                withImgRounds.add(withImg)
                report.appendLine(withImg.format("ab-r${round + 1}"))

                val withoutImg = runDatasetBenchmark(context, 10_000, withImages = false)
                withoutImgRounds.add(withoutImg)
                report.appendLine(withoutImg.format("ab-r${round + 1}"))
            }

            report.appendLine(
                "A/B 10k median-of-rounds | " +
                    "withImages: sync=${withImgRounds.map { it.initialSyncMs }.sorted()[1]}ms, " +
                    "inc100=${withImgRounds.map { it.incSyncMs }.sorted()[1]}ms, " +
                    "searchPostMed=${withImgRounds.map { it.postMedianMs }.sorted()[1]}ms, " +
                    "searchPostP95=${withImgRounds.map { it.postP95Ms }.sorted()[1]}ms, " +
                    "db=${"%.2f".format(withImgRounds.map { it.dbSizeMb }.sorted()[1])}MB"
            )
            report.appendLine(
                "A/B 10k median-of-rounds | " +
                    "withoutImages: sync=${withoutImgRounds.map { it.initialSyncMs }.sorted()[1]}ms, " +
                    "inc100=${withoutImgRounds.map { it.incSyncMs }.sorted()[1]}ms, " +
                    "searchPostMed=${withoutImgRounds.map { it.postMedianMs }.sorted()[1]}ms, " +
                    "searchPostP95=${withoutImgRounds.map { it.postP95Ms }.sorted()[1]}ms, " +
                    "db=${"%.2f".format(withoutImgRounds.map { it.dbSizeMb }.sorted()[1])}MB"
            )
            Log.i("VoltDexP10Benchmark", report.toString())
        }
    }

    private suspend fun runDatasetBenchmark(
        context: Context,
        totalProducts: Int,
        withImages: Boolean
    ): BenchResult {
        val dbName = "voltdex_bench_${totalProducts}_${withImages}_${System.nanoTime()}.db"
        val db = Room.databaseBuilder(context, VoltDexDatabase::class.java, dbName)
            .addMigrations(*VoltDexDatabase.ALL_MIGRATIONS)
            .build()
        val server = MockWebServer()
        val requestCount = AtomicInteger(0)

        try {
            val pageSize = 100
            val totalPages = (totalProducts + pageSize - 1) / pageSize
            val uuids = Array(totalProducts) { idx ->
                UUID(0x10000000L + totalProducts.toLong(), idx.toLong()).toString()
            }
            val currentVersion = AtomicInteger(1)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requestCount.incrementAndGet()
                    val path = request.path ?: return MockResponse().setResponseCode(404)
                    val v = currentVersion.get()
                    return when {
                        path == "/api/v1/catalogue/version" -> MockResponse().setBody(
                            """{"version":$v,"publishedAt":"2026-12-28T0$v:00:00Z","changeSummary":"bench v$v"}"""
                        )
                        path == "/api/v1/companies" -> MockResponse().setBody(
                            """[{"id":"bench-co","displayName":"Bench Electrical","active":true,"updatedAt":"2026-12-28T01:00:00Z"}]"""
                        )
                        path.startsWith("/api/v1/products?") -> {
                            val page = path.substringAfter("page=").substringBefore("&").toInt()
                            val start = page * pageSize
                            val end = minOf(start + pageSize, totalProducts)
                            val items = buildString {
                                append('[')
                                for (i in start until end) {
                                    if (i > start) append(',')
                                    appendProductJson(this, uuids[i], i, withImages, version = 1)
                                }
                                append(']')
                            }
                            MockResponse().setBody(
                                """{"items":$items,"page":$page,"size":$pageSize,"totalElements":$totalProducts,"totalPages":$totalPages,"hasNext":${page + 1 < totalPages}}"""
                            )
                        }
                        path.startsWith("/api/v1/products/changes?") -> {
                            val changedCount = minOf(100, totalProducts)
                            val items = buildString {
                                append('[')
                                for (i in 0 until changedCount) {
                                    if (i > 0) append(',')
                                    append("""{"changeType":"UPSERT","version":2,"variant":""")
                                    appendProductJson(this, uuids[i], i, withImages, version = 2, priceBump = 5)
                                    append('}')
                                }
                                append(']')
                            }
                            MockResponse().setBody(
                                """{"sinceVersion":1,"currentVersion":2,"changes":$items,"page":0,"size":$pageSize,"totalElements":$changedCount,"totalPages":1,"hasNext":false}"""
                            )
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()

            val repo = ProductRepository(db)
            val engine = CatalogueSyncEngine(
                database = db,
                apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
                configuredBackendUrl = server.url("/").toString(),
                allowLocalHttp = true,
                retryDelayMs = { 0L },
                pageSize = pageSize
            )

            requestCount.set(0)
            var initialResult: SyncResult? = null
            val initialSyncMs = measureTimeMillis {
                initialResult = engine.sync()
            }
            assertTrue(initialResult is SyncResult.InitialSyncComplete)
            val initialRequests = requestCount.get()
            assertEquals(totalProducts, repo.getCounts().first)

            val pre = measureSearchLatencies(repo)

            currentVersion.set(2)
            requestCount.set(0)
            var incResult: SyncResult? = null
            val incSyncMs = measureTimeMillis {
                incResult = engine.sync()
            }
            assertTrue(incResult is SyncResult.IncrementalSyncComplete)
            val incRequests = requestCount.get()

            val post = measureSearchLatencies(repo)

            val runtime = Runtime.getRuntime()
            val heapAfterMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)

            val dbFile = context.getDatabasePath(dbName)
            val walFile = File("${dbFile.path}-wal")
            val shmFile = File("${dbFile.path}-shm")
            val dbSizeMb = (dbFile.length() + walFile.length() + shmFile.length()) / (1024.0 * 1024.0)

            return BenchResult(
                totalProducts = totalProducts,
                withImages = withImages,
                initialSyncMs = initialSyncMs,
                initialRequests = initialRequests,
                incSyncMs = incSyncMs,
                incRequests = incRequests,
                preMedianMs = pre.median,
                preP95Ms = pre.p95,
                postMedianMs = post.median,
                postP95Ms = post.p95,
                postMinMs = post.min,
                postMaxMs = post.max,
                dbSizeMb = dbSizeMb,
                heapAfterMb = heapAfterMb
            )
        } finally {
            server.shutdown()
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    private data class LatencyStats(val median: Long, val p95: Long, val min: Long, val max: Long)

    private suspend fun measureSearchLatencies(repo: ProductRepository): LatencyStats {
        val queries = listOf(
            "6a switch",
            "switch 6 amp",
            "16a socket",
            "bench mcb",
            "white switch",
            "2.5 mm wire"
        )
        // Warmup all queries once before timing
        queries.forEach { repo.searchPaged(it) }
        val timings = ArrayList<Long>(queries.size * 10)
        repeat(10) {
            queries.forEach { q ->
                timings.add(repo.searchPaged(q).executionTimeMs)
            }
        }
        timings.sort()
        return LatencyStats(
            median = timings[timings.size / 2],
            p95 = timings[((timings.size - 1) * 95) / 100],
            min = timings.first(),
            max = timings.last()
        )
    }

    private fun appendProductJson(
        out: StringBuilder,
        uuid: String,
        index: Int,
        withImages: Boolean,
        version: Int,
        priceBump: Int = 0
    ) {
        val category = when (index % 4) {
            0 -> "Switches"
            1 -> "Sockets"
            2 -> "MCBs"
            else -> "Wires"
        }
        val name = when (index % 4) {
            0 -> "6A Modular Switch"
            1 -> "16A Power Socket"
            2 -> "16A SP MCB"
            else -> "2.5 mm² Copper Wire"
        }
        val rating = if (index % 4 == 0) "6A" else "16A"
        val colour = if (index % 2 == 0) "White" else "Black"
        val price = (100 + (index % 500) + priceBump).toString() + ".50"
        val imgField = if (withImages) """"/api/v1/images/$uuid/thumb?v=$version"""" else "null"
        val fullImgField = if (withImages) """"/api/v1/images/$uuid/detail?v=$version"""" else "null"
        out.append(
            """{"id":"$uuid","companyId":"bench-co","companyName":"Bench Electrical","productCode":"${(index / 2).toString().padStart(5, '0')}","productName":"$name","category":"$category","series":"Bench","description":"Synthetic benchmark product $index","colour":"$colour","currentRating":"$rating","voltage":"240V","modules":1,"priceInr":$price,"priceType":"MRP","unit":"Pcs","packQuantity":10,"thumbnailUrl":$imgField,"imageUrl":$fullImgField,"imageVersion":$version,"active":true,"catalogueVersion":$version,"createdAt":"2026-12-28T01:00:00Z","updatedAt":"2026-12-28T01:00:00Z"}"""
        )
    }
}
