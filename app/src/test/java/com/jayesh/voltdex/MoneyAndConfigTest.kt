package com.jayesh.voltdex

import com.jayesh.voltdex.data.remote.BackendUrlConfig
import com.jayesh.voltdex.data.remote.VoltDexNetworkFactory
import com.jayesh.voltdex.data.remote.dto.ProductChangeResponseDto
import com.jayesh.voltdex.data.remote.dto.ProductVariantResponseDto
import com.jayesh.voltdex.data.sync.CatalogueSyncWorker
import com.jayesh.voltdex.data.sync.InvalidApiResponseException
import com.jayesh.voltdex.data.sync.RemoteDtoMapper
import com.jayesh.voltdex.data.sync.SyncResult
import com.jayesh.voltdex.utils.MoneyConverter
import androidx.work.ListenableWorker
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class MoneyAndConfigTest {

    @Test
    fun exactInrToPaiseConversionAvoidsFloatingPointErrors() {
        assertEquals(0L, MoneyConverter.inrToPaise(BigDecimal("0.00")))
        assertEquals(1L, MoneyConverter.inrToPaise(BigDecimal("0.01")))
        assertEquals(110L, MoneyConverter.inrToPaise(BigDecimal("1.10")))
        assertEquals(115L, MoneyConverter.inrToPaise(BigDecimal("1.15")))
        assertEquals(1999L, MoneyConverter.inrToPaise(BigDecimal("19.99")))
        assertEquals(32550L, MoneyConverter.inrToPaise(BigDecimal("325.50")))
        assertEquals(123456L, MoneyConverter.inrToPaise(BigDecimal("1234.56")))
        assertEquals(285000L, MoneyConverter.inrToPaise(BigDecimal("2850.00")))
        assertEquals(999999999999L, MoneyConverter.inrToPaise(BigDecimal("9999999999.99")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativePrice() {
        MoneyConverter.inrToPaise(BigDecimal("-0.01"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMoreThanTwoDecimalPlaces() {
        MoneyConverter.inrToPaise(BigDecimal("12.345"))
    }

    @Test
    fun backendUrlConfigEnforcesHttpsInReleaseAndAllowsLocalHttpInDebugOnly() {
        assertTrue(BackendUrlConfig.validate("", allowLocalHttp = false) is BackendUrlConfig.ValidationResult.NotConfigured)
        assertTrue(BackendUrlConfig.validate("http://10.0.2.2:8080/", allowLocalHttp = true) is BackendUrlConfig.ValidationResult.Valid)
        assertTrue(BackendUrlConfig.validate("http://localhost:8080", allowLocalHttp = true) is BackendUrlConfig.ValidationResult.Valid)
        assertTrue(BackendUrlConfig.validate("http://127.0.0.1:8080/", allowLocalHttp = true) is BackendUrlConfig.ValidationResult.Valid)
        assertTrue(BackendUrlConfig.validate("http://10.0.2.2:8080/", allowLocalHttp = false) is BackendUrlConfig.ValidationResult.Invalid)
        assertTrue(BackendUrlConfig.validate("http://api.voltdex.example/", allowLocalHttp = true) is BackendUrlConfig.ValidationResult.Invalid)
        assertTrue(BackendUrlConfig.validate("https://api.voltdex.example/", allowLocalHttp = false) is BackendUrlConfig.ValidationResult.Valid)
        assertTrue(BackendUrlConfig.validate("https://user:pass@api.voltdex.example/", allowLocalHttp = false) is BackendUrlConfig.ValidationResult.Invalid)
    }

    @Test
    fun parsesExactSpringBootJsonContractsIncludingNullablesAndBigDecimals() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setBody(
                    """{"status":"UP","timestamp":"2026-12-28T14:02:40.789685Z"}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"version":16,"publishedAt":"2026-12-28T12:11:32.215081Z","changeSummary":"Image updated for SW-06-WH"}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """[{"id":"demo-electrical","displayName":"Demo Electrical","active":true,"updatedAt":"2026-12-28T08:46:03.012838Z"}]"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "85759cdb-6f80-4fb3-b0b1-d34532f34f75",
                          "companyId": "demo-electrical",
                          "companyName": "Demo Electrical",
                          "productCode": "00101",
                          "productName": "6A Modular Switch",
                          "category": "Switches",
                          "series": "Demo",
                          "description": "One-way switch",
                          "colour": "White",
                          "currentRating": "6A",
                          "voltage": "240V",
                          "modules": 1,
                          "priceInr": 125.00,
                          "priceType": "DEMO_MRP",
                          "unit": "Pcs",
                          "packQuantity": 10,
                          "thumbnailUrl": "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2",
                          "imageUrl": "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/detail?v=2",
                          "imageVersion": 2,
                          "active": true,
                          "catalogueVersion": 16,
                          "createdAt": "2026-12-28T08:47:17.167334Z",
                          "updatedAt": "2026-12-28T12:11:32.215081Z"
                        },
                        {
                          "id": "77d34130-1119-4312-834f-f323d967152f",
                          "companyId": "demo-electrical",
                          "companyName": "Demo Electrical",
                          "productCode": "00401",
                          "productName": "2.5 mm² Copper Wire",
                          "category": "Wires",
                          "series": null,
                          "description": null,
                          "colour": null,
                          "currentRating": null,
                          "voltage": null,
                          "modules": null,
                          "priceInr": 9999999999.99,
                          "priceType": "MRP",
                          "unit": "Coil",
                          "packQuantity": 1,
                          "thumbnailUrl": null,
                          "imageUrl": null,
                          "imageVersion": 1,
                          "active": true,
                          "catalogueVersion": 16,
                          "createdAt": "2026-12-28T08:47:17.167334Z",
                          "updatedAt": "2026-12-28T08:47:17.167334Z"
                        }
                      ],
                      "page": 0,
                      "size": 100,
                      "totalElements": 2,
                      "totalPages": 1,
                      "hasNext": false
                    }
                    """.trimIndent()
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "sinceVersion": 15,
                      "currentVersion": 16,
                      "changes": [
                        {
                          "changeType": "RETIRED",
                          "version": 16,
                          "variant": {
                            "id": "680daa0b-8dd9-4101-bf4e-f97ef7eb4e26",
                            "companyId": "demo-electrical",
                            "companyName": "Demo Electrical",
                            "productCode": "00101",
                            "productName": "6A Modular Switch",
                            "category": "Switches",
                            "series": "Demo",
                            "description": "One-way switch",
                            "colour": "Black",
                            "currentRating": "6A",
                            "voltage": "240V",
                            "modules": 1,
                            "priceInr": 110.00,
                            "priceType": "DEMO_MRP",
                            "unit": "Pcs",
                            "packQuantity": 10,
                            "thumbnailUrl": null,
                            "imageUrl": null,
                            "imageVersion": 1,
                            "active": false,
                            "catalogueVersion": 16,
                            "createdAt": "2026-12-28T08:47:17.167334Z",
                            "updatedAt": "2026-12-28T12:11:32.215081Z"
                          }
                        }
                      ],
                      "page": 0,
                      "size": 100,
                      "totalElements": 1,
                      "totalPages": 1,
                      "hasNext": false
                    }
                    """.trimIndent()
                )
            )

            val api = VoltDexNetworkFactory.createApi(server.url("/"))
            assertEquals("UP", api.getHealth().status)
            assertEquals(16L, api.getCatalogueVersion().version)

            val company = RemoteDtoMapper.mapCompany(api.getCompanies().single())
            assertEquals("demo-electrical", company.remoteId)
            assertEquals("Demo Electrical", company.displayName)
            assertTrue(company.active)

            val page = api.getProducts(page = 0, size = 100)
            val items = page.items!!.map { RemoteDtoMapper.mapProduct(it) }
            assertEquals(2, items.size)
            assertEquals("00101", items[0].productCode) // leading zeros preserved
            assertEquals(12500L, items[0].pricePaise)
            assertEquals("/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2", items[0].thumbnailUrl)
            assertEquals(2, items[0].imageVersion)

            assertEquals("", items[1].colour)
            assertNull(items[1].moduleCount)
            assertNull(items[1].thumbnailUrl)
            assertEquals(999999999999L, items[1].pricePaise)

            val changes = api.getProductChanges(sinceVersion = 15L, page = 0, size = 100)
            val retired = RemoteDtoMapper.mapChange(changes.changes!!.single(), sinceVersion = 15L, targetVersion = 16L)
            assertEquals(false, retired.active)
            assertEquals("680daa0b-8dd9-4101-bf4e-f97ef7eb4e26", retired.remoteId)
        } finally {
            server.shutdown()
        }
    }

    private fun sampleVariantDto(
        active: Boolean = true,
        catalogueVersion: Long = 16L
    ) = ProductVariantResponseDto(
        id = "680daa0b-8dd9-4101-bf4e-f97ef7eb4e26",
        companyId = "demo-electrical",
        companyName = "Demo Electrical",
        productCode = "00101",
        productName = "6A Switch",
        category = "Switches",
        series = null,
        description = null,
        colour = "White",
        currentRating = "6A",
        voltage = "240V",
        modules = 1,
        priceInr = BigDecimal("110.00"),
        priceType = "MRP",
        unit = "Pcs",
        packQuantity = 10,
        thumbnailUrl = null,
        imageUrl = null,
        imageVersion = 1,
        active = active,
        catalogueVersion = catalogueVersion,
        createdAt = "2026-12-28T08:00:00Z",
        updatedAt = "2026-12-28T08:00:00Z"
    )

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsChangeVersionNotAfterSinceVersion() {
        RemoteDtoMapper.mapChange(
            ProductChangeResponseDto("UPSERT", 15L, sampleVariantDto(active = true, catalogueVersion = 15L)),
            sinceVersion = 15L,
            targetVersion = 16L
        )
    }

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsChangeVersionExceedingTargetVersion() {
        RemoteDtoMapper.mapChange(
            ProductChangeResponseDto("UPSERT", 17L, sampleVariantDto(active = true, catalogueVersion = 17L)),
            sinceVersion = 15L,
            targetVersion = 16L
        )
    }

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsVariantCatalogueVersionMismatch() {
        RemoteDtoMapper.mapChange(
            ProductChangeResponseDto("UPSERT", 16L, sampleVariantDto(active = true, catalogueVersion = 15L)),
            sinceVersion = 15L,
            targetVersion = 16L
        )
    }

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsUpsertWithInactiveVariant() {
        RemoteDtoMapper.mapChange(
            ProductChangeResponseDto("UPSERT", 16L, sampleVariantDto(active = false, catalogueVersion = 16L)),
            sinceVersion = 15L,
            targetVersion = 16L
        )
    }

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsRetiredWithActiveVariant() {
        RemoteDtoMapper.mapChange(
            ProductChangeResponseDto("RETIRED", 16L, sampleVariantDto(active = true, catalogueVersion = 16L)),
            sinceVersion = 15L,
            targetVersion = 16L
        )
    }

    @Test
    fun workerRetriesAreBoundedForOfflineConflictAndTransientFailures() {
        val offline = SyncResult.Offline("offline")
        val conflict = SyncResult.ConflictRetryLater("conflict")
        val transient = SyncResult.Failed("http 503", retryable = true)
        val permanent = SyncResult.Failed("invalid", retryable = false)

        assertEquals(ListenableWorker.Result.retry(), CatalogueSyncWorker.mapOutcomeToWorkerResult(offline, 0))
        assertEquals(ListenableWorker.Result.retry(), CatalogueSyncWorker.mapOutcomeToWorkerResult(offline, CatalogueSyncWorker.MAX_WORKER_RETRIES - 1))
        assertEquals(ListenableWorker.Result.failure(), CatalogueSyncWorker.mapOutcomeToWorkerResult(offline, CatalogueSyncWorker.MAX_WORKER_RETRIES))

        assertEquals(ListenableWorker.Result.retry(), CatalogueSyncWorker.mapOutcomeToWorkerResult(conflict, 0))
        assertEquals(ListenableWorker.Result.failure(), CatalogueSyncWorker.mapOutcomeToWorkerResult(conflict, CatalogueSyncWorker.MAX_WORKER_RETRIES))

        assertEquals(ListenableWorker.Result.retry(), CatalogueSyncWorker.mapOutcomeToWorkerResult(transient, 1))
        assertEquals(ListenableWorker.Result.failure(), CatalogueSyncWorker.mapOutcomeToWorkerResult(transient, CatalogueSyncWorker.MAX_WORKER_RETRIES))

        assertEquals(ListenableWorker.Result.failure(), CatalogueSyncWorker.mapOutcomeToWorkerResult(permanent, 0))
        assertEquals(ListenableWorker.Result.success(), CatalogueSyncWorker.mapOutcomeToWorkerResult(SyncResult.AlreadyRunning, 0))
    }

    @Test(expected = InvalidApiResponseException::class)
    fun rejectsMalformedUuid() {
        RemoteDtoMapper.normalizeUuid("not-a-uuid", "variant.id")
    }
}
