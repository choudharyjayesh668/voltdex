package com.jayesh.voltdex

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.repository.ProductRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoltDexDatabaseTest {

    private lateinit var database: VoltDexDatabase
    private lateinit var repository: ProductRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, VoltDexDatabase::class.java)
            .build()
        repository = ProductRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun seedsExactlyTenThousandProductsAndDoesNotDuplicate() = runTest {
        repository.ensureSeeded()
        val (productsFirst, companiesFirst) = repository.getCounts()
        val ftsCount = database.productDao().ftsCount()

        assertEquals(10, companiesFirst)
        assertEquals(10_000, productsFirst)
        assertEquals(10_000, ftsCount)

        // Calling ensureSeeded again must not duplicate rows
        repository.ensureSeeded()
        val (productsSecond, companiesSecond) = repository.getCounts()
        assertEquals(10, companiesSecond)
        assertEquals(10_000, productsSecond)
    }

    @Test
    fun searchAccuracyAndSpecialCharacters() = runTest {
        repository.ensureSeeded()

        val sixASwitch = repository.search("6a switch")
        assertTrue(sixASwitch.products.isNotEmpty())
        assertTrue(sixASwitch.products.all { it.currentRating == "6A" })
        assertTrue(sixASwitch.products.none { it.currentRating == "16A" })

        val switchSixAmp = repository.search("switch 6 amp")
        assertTrue(switchSixAmp.products.isNotEmpty())

        val anchorWhite = repository.search("anchor white switch")
        assertTrue(anchorWhite.products.isNotEmpty())
        assertTrue(anchorWhite.products.all { it.companyName == "Anchor" && it.colour == "White" })

        val sixteenASocket = repository.search("16a socket")
        assertTrue(sixteenASocket.products.isNotEmpty())
        assertTrue(sixteenASocket.products.all { it.currentRating == "16A" })

        val wire = repository.search("2.5 mm wire")
        assertTrue(wire.products.isNotEmpty())

        val havellsMcb = repository.search("havells mcb")
        assertTrue(havellsMcb.products.isNotEmpty())
        assertTrue(havellsMcb.products.all { it.companyName == "Havells" })

        val malformed = repository.search("\"***---(((:")
        assertTrue(malformed.products.isEmpty())
    }
}
