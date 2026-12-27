package com.jayesh.voltdex.data.local

import com.jayesh.voltdex.data.entity.CompanyEntity
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity
import com.jayesh.voltdex.utils.SearchQueryBuilder
import kotlin.random.Random

/**
 * Deterministic generator for 10 companies and 10,000 synthetic electrical products.
 * All prices are clearly tagged as DEMO data.
 */
object DemoDataGenerator {

    const val TARGET_COMPANY_COUNT = 10
    const val TARGET_PRODUCT_COUNT = 10_000
    private const val FIXED_TIMESTAMP = 1_766_000_000_000L
    private const val EFFECTIVE_DATE = "2026-01-01"

    private val companySpecs = listOf(
        CompanySpec(1L, "Anchor", "ANC", listOf("Roma", "Penta", "Ziva", "Rider")),
        CompanySpec(2L, "Havells", "HAV", listOf("Fabio", "Reo", "Oro", "Coral")),
        CompanySpec(3L, "Polycab", "POL", listOf("Optima", "Etira", "Green", "Silencio")),
        CompanySpec(4L, "CONA", "CON", listOf("Sino", "Glitz", "Prime", "Aura")),
        CompanySpec(5L, "IndoAsian", "IND", listOf("Shynora", "Elvira", "Caretron", "Optipro")),
        CompanySpec(6L, "Penta", "PNT", listOf("Classic", "Modular", "Plus", "Eco")),
        CompanySpec(7L, "Legrand", "LEG", listOf("Myrius", "Arteor", "Lyncus", "RX3")),
        CompanySpec(8L, "Schneider Electric", "SCH", listOf("Opale", "Livia", "Acti9", "AvatarOn")),
        CompanySpec(9L, "GM", "GMX", listOf("FourFive", "G9", "Cube", "Zen")),
        CompanySpec(10L, "Finolex", "FIN", listOf("FR-LSH", "Finogold", "Smart", "Safelite"))
    )

    private val categories = listOf(
        "Switches",
        "Sockets",
        "Wires",
        "MCBs",
        "RCCBs",
        "Distribution boards",
        "Fan regulators",
        "Modular plates",
        "LED lights",
        "Extension boards",
        "Bell switches",
        "Electrical accessories"
    )

    private val colours = listOf("White", "Ivory", "Black", "Grey", "Silver", "Red", "Blue", "Yellow")
    private val switchRatings = listOf("6A", "10A", "16A", "20A", "25A", "32A")
    private val mcbRatings = listOf("6A", "10A", "16A", "20A", "25A", "32A", "40A", "63A")
    private val wireSizes = listOf("0.75 mm", "1.0 mm", "1.5 mm", "2.5 mm", "4.0 mm", "6.0 mm", "10.0 mm")
    private val plateModules = listOf(1, 2, 3, 4, 6, 8, 12, 18)
    private val wattages = listOf("5W", "7W", "9W", "12W", "15W", "18W", "22W", "36W")
    private val priceTypes = listOf("DEMO MRP", "DEMO LP")

    fun generateCompanies(): List<CompanyEntity> {
        return companySpecs.map {
            CompanyEntity(
                id = it.id,
                name = it.name,
                priceListEffectiveDate = EFFECTIVE_DATE,
                lastUpdatedTimestamp = FIXED_TIMESTAMP
            )
        }
    }

    /**
     * Generates exactly [TARGET_PRODUCT_COUNT] (10,000) products distributed evenly across
     * the 10 companies (1,000 per company), including colour variants sharing product codes.
     */
    fun generateProductsAndFts(): Pair<List<ProductEntity>, List<ProductFtsEntity>> {
        val random = Random(42_026L)
        val products = ArrayList<ProductEntity>(TARGET_PRODUCT_COUNT)
        val ftsEntries = ArrayList<ProductFtsEntity>(TARGET_PRODUCT_COUNT)

        var nextId = 1L
        val productsPerCompany = TARGET_PRODUCT_COUNT / companySpecs.size

        for (company in companySpecs) {
            var generatedForCompany = 0
            var skuCounter = 100

            while (generatedForCompany < productsPerCompany) {
                val category = categories[skuCounter % categories.size]
                val series = company.series[random.nextInt(company.series.size)]
                val baseCode = "${company.codePrefix}-${categoryCode(category)}-${1000 + skuCounter}"
                val priceType = priceTypes[random.nextInt(priceTypes.size)]
                skuCounter++

                val spec = buildSpec(category, random)
                // Generate 1 to 2 colour variants sharing the same product code
                val variantCount = minOf(
                    if (skuCounter % 2 == 0) 2 else 1,
                    productsPerCompany - generatedForCompany
                )
                val selectedColours = colours.shuffled(random).take(variantCount)

                for (colour in selectedColours) {
                    val id = nextId++
                    val pricePaise = (spec.basePriceRupees + random.nextInt(0, 120)) * 100L +
                        (random.nextInt(0, 2) * 50L)
                    // Individually assign image references per variant (even if sharing productCode).
                    // Roughly 20% (id % 5 == 0) intentionally remain null to exercise fallback icons.
                    val demoRef = DemoImageCatalog.demoReferenceForProduct(id = id, category = category)

                    val product = ProductEntity(
                        id = id,
                        companyId = company.id,
                        productName = spec.name,
                        productCode = baseCode,
                        category = category,
                        series = series,
                        description = "${spec.description} | Colour: $colour | Synthetic demo record",
                        colour = colour,
                        currentRating = spec.currentRating,
                        voltage = spec.voltage,
                        moduleCount = spec.moduleCount,
                        pricePaise = pricePaise,
                        priceType = priceType,
                        packingQuantity = spec.packingQuantity,
                        unit = spec.unit,
                        lastUpdatedTimestamp = FIXED_TIMESTAMP,
                        thumbnailUrl = demoRef,
                        imageUrl = demoRef,
                        imageVersion = 1
                    )
                    products.add(product)

                    val fts = ProductFtsEntity(
                        rowId = id,
                        productName = SearchQueryBuilder.normalizeForIndex(spec.name),
                        productCode = SearchQueryBuilder.normalizeForIndex(baseCode),
                        companyName = SearchQueryBuilder.normalizeForIndex(company.name),
                        category = SearchQueryBuilder.normalizeForIndex(category),
                        series = SearchQueryBuilder.normalizeForIndex(series),
                        description = SearchQueryBuilder.normalizeForIndex(spec.description),
                        colour = SearchQueryBuilder.normalizeForIndex(colour),
                        currentRating = SearchQueryBuilder.normalizeForIndex(spec.currentRating),
                        voltage = SearchQueryBuilder.normalizeForIndex(spec.voltage)
                    )
                    ftsEntries.add(fts)

                    generatedForCompany++
                }
            }
        }

        return products to ftsEntries
    }

    private fun buildSpec(category: String, random: Random): ProductSpec {
        return when (category) {
            "Switches" -> {
                val rating = switchRatings[random.nextInt(switchRatings.size)]
                val way = if (random.nextBoolean()) "1-Way" else "2-Way"
                ProductSpec(
                    name = "$rating $way Modular Switch",
                    description = "$rating $way flush mount modular switch with silver alloy contacts",
                    currentRating = rating,
                    voltage = "240V",
                    moduleCount = if (rating == "6A" || rating == "10A") 1 else 2,
                    basePriceRupees = if (rating == "6A") 45 else 95,
                    packingQuantity = 20,
                    unit = "Pcs"
                )
            }
            "Sockets" -> {
                val rating = listOf("6A", "16A", "25A")[random.nextInt(3)]
                val type = if (rating == "16A") "Power Socket with Shutter" else "Multi-Pin Socket"
                ProductSpec(
                    name = "$rating $type",
                    description = "$rating modular electrical socket with child safety shutter",
                    currentRating = rating,
                    voltage = "240V",
                    moduleCount = 2,
                    basePriceRupees = if (rating == "6A") 85 else 145,
                    packingQuantity = 10,
                    unit = "Pcs"
                )
            }
            "Wires" -> {
                val size = wireSizes[random.nextInt(wireSizes.size)]
                ProductSpec(
                    name = "$size FR-LSH Copper Wire",
                    description = "$size flame retardant low smoke halogen copper building wire coil 90m",
                    currentRating = when (size) {
                        "0.75 mm" -> "6A"
                        "1.0 mm" -> "10A"
                        "1.5 mm" -> "16A"
                        "2.5 mm" -> "20A"
                        "4.0 mm" -> "25A"
                        "6.0 mm" -> "32A"
                        else -> "40A"
                    },
                    voltage = "1100V",
                    moduleCount = null,
                    basePriceRupees = 1200 + random.nextInt(0, 2800),
                    packingQuantity = 1,
                    unit = "Coil"
                )
            }
            "MCBs" -> {
                val rating = mcbRatings[random.nextInt(mcbRatings.size)]
                val pole = listOf("SP", "DP", "TP", "FP")[random.nextInt(4)]
                ProductSpec(
                    name = "$rating $pole C-Curve MCB",
                    description = "$rating $pole miniature circuit breaker 10kA breaking capacity",
                    currentRating = rating,
                    voltage = "240V/415V",
                    moduleCount = when (pole) {
                        "SP" -> 1
                        "DP" -> 2
                        "TP" -> 3
                        else -> 4
                    },
                    basePriceRupees = 180 + random.nextInt(0, 650),
                    packingQuantity = 6,
                    unit = "Pcs"
                )
            }
            "RCCBs" -> {
                val rating = listOf("25A", "40A", "63A")[random.nextInt(3)]
                val sens = listOf("30mA", "100mA", "300mA")[random.nextInt(3)]
                ProductSpec(
                    name = "$rating $sens 2-Pole RCCB",
                    description = "$rating residual current circuit breaker $sens sensitivity",
                    currentRating = rating,
                    voltage = "240V",
                    moduleCount = 2,
                    basePriceRupees = 1600 + random.nextInt(0, 1200),
                    packingQuantity = 1,
                    unit = "Pcs"
                )
            }
            "Distribution boards" -> {
                val ways = listOf(4, 6, 8, 12, 16)[random.nextInt(5)]
                val door = if (random.nextBoolean()) "Double Door" else "Single Door"
                ProductSpec(
                    name = "$ways Way SPN $door Distribution Board",
                    description = "Metal enclosure $ways way $door DB box with neutral and earth bar",
                    currentRating = "63A",
                    voltage = "240V",
                    moduleCount = ways,
                    basePriceRupees = 950 + ways * 120,
                    packingQuantity = 1,
                    unit = "Set"
                )
            }
            "Fan regulators" -> {
                val mod = if (random.nextBoolean()) 1 else 2
                ProductSpec(
                    name = "5-Step Rotary Fan Regulator (${mod}M)",
                    description = "Stepped hum-free ceiling fan speed regulator",
                    currentRating = "6A",
                    voltage = "240V",
                    moduleCount = mod,
                    basePriceRupees = 240 + mod * 60,
                    packingQuantity = 10,
                    unit = "Pcs"
                )
            }
            "Modular plates" -> {
                val mod = plateModules[random.nextInt(plateModules.size)]
                ProductSpec(
                    name = "${mod}M Modular Cover Plate",
                    description = "$mod module polycarbonate flush modular switch plate with inner frame",
                    currentRating = "N/A",
                    voltage = "N/A",
                    moduleCount = mod,
                    basePriceRupees = 55 + mod * 28,
                    packingQuantity = 10,
                    unit = "Pcs"
                )
            }
            "LED lights" -> {
                val watt = wattages[random.nextInt(wattages.size)]
                val kind = listOf("Downlight", "Batten", "Bulb", "Panel Light")[random.nextInt(4)]
                ProductSpec(
                    name = "$watt LED $kind",
                    description = "$watt cool daylight energy saving LED $kind",
                    currentRating = "N/A",
                    voltage = "240V",
                    moduleCount = null,
                    basePriceRupees = 110 + random.nextInt(0, 500),
                    packingQuantity = 10,
                    unit = "Pcs"
                )
            }
            "Extension boards" -> {
                val sockets = listOf(3, 4, 6)[random.nextInt(3)]
                ProductSpec(
                    name = "$sockets-Socket Extension Board with Surge Protector",
                    description = "6A $sockets socket spike guard power strip with 2m cord",
                    currentRating = "6A",
                    voltage = "240V",
                    moduleCount = null,
                    basePriceRupees = 280 + sockets * 65,
                    packingQuantity = 5,
                    unit = "Pcs"
                )
            }
            "Bell switches" -> {
                ProductSpec(
                    name = "6A Modular Bell Push Switch",
                    description = "6A momentary bell push switch with illuminated indicator",
                    currentRating = "6A",
                    voltage = "240V",
                    moduleCount = 1,
                    basePriceRupees = 68,
                    packingQuantity = 20,
                    unit = "Pcs"
                )
            }
            else -> {
                val kind = listOf("Blanking Plate", "Indicator Lamp", "RJ45 Data Jack", "TV Coaxial Socket", "USB Charger Socket")[random.nextInt(5)]
                ProductSpec(
                    name = "Modular $kind",
                    description = "Electrical accessory $kind compatible with modular plates",
                    currentRating = "6A",
                    voltage = "240V",
                    moduleCount = 1,
                    basePriceRupees = 40 + random.nextInt(0, 350),
                    packingQuantity = 10,
                    unit = "Pcs"
                )
            }
        }
    }

    private fun categoryCode(category: String): String = when (category) {
        "Switches" -> "SW"
        "Sockets" -> "SK"
        "Wires" -> "WR"
        "MCBs" -> "MCB"
        "RCCBs" -> "RCB"
        "Distribution boards" -> "DB"
        "Fan regulators" -> "FR"
        "Modular plates" -> "MP"
        "LED lights" -> "LED"
        "Extension boards" -> "EXT"
        "Bell switches" -> "BL"
        else -> "ACC"
    }

    private data class CompanySpec(
        val id: Long,
        val name: String,
        val codePrefix: String,
        val series: List<String>
    )

    private data class ProductSpec(
        val name: String,
        val description: String,
        val currentRating: String,
        val voltage: String,
        val moduleCount: Int?,
        val basePriceRupees: Int,
        val packingQuantity: Int,
        val unit: String
    )
}
