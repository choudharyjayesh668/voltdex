package com.jayesh.voltdex.data.local

import androidx.annotation.DrawableRes
import com.jayesh.voltdex.R
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.utils.ProductImageResolver

/**
 * Local catalog of reusable synthetic demonstration product illustrations.
 * Completely offline and strictly separate from future remote backend image URLs.
 */
object DemoImageCatalog {

    const val KEY_SWITCH = "switch"
    const val KEY_SOCKET = "socket"
    const val KEY_MCB = "mcb"
    const val KEY_RCCB = "rccb"
    const val KEY_WIRE = "wire"
    const val KEY_FAN_REGULATOR = "fan_regulator"
    const val KEY_DISTRIBUTION_BOARD = "distribution_board"
    const val KEY_EXTENSION_BOARD = "extension_board"
    const val KEY_LED_BULB = "led_bulb"
    const val KEY_MODULAR_PLATE = "modular_plate"
    const val KEY_BELL_SWITCH = "bell_switch"
    const val KEY_ACCESSORY = "accessory"

    val allAssetKeys: List<String> = listOf(
        KEY_SWITCH,
        KEY_SOCKET,
        KEY_MCB,
        KEY_RCCB,
        KEY_WIRE,
        KEY_FAN_REGULATOR,
        KEY_DISTRIBUTION_BOARD,
        KEY_EXTENSION_BOARD,
        KEY_LED_BULB,
        KEY_MODULAR_PLATE,
        KEY_BELL_SWITCH,
        KEY_ACCESSORY
    )

    @DrawableRes
    fun drawableForKey(key: String): Int? = when (key) {
        KEY_SWITCH -> R.drawable.demo_switch
        KEY_SOCKET -> R.drawable.demo_socket
        KEY_MCB -> R.drawable.demo_mcb
        KEY_RCCB -> R.drawable.demo_rccb
        KEY_WIRE -> R.drawable.demo_wire
        KEY_FAN_REGULATOR -> R.drawable.demo_fan_regulator
        KEY_DISTRIBUTION_BOARD -> R.drawable.demo_distribution_board
        KEY_EXTENSION_BOARD -> R.drawable.demo_extension_board
        KEY_LED_BULB -> R.drawable.demo_led_bulb
        KEY_MODULAR_PLATE -> R.drawable.demo_modular_plate
        KEY_BELL_SWITCH -> R.drawable.demo_bell_switch
        KEY_ACCESSORY -> R.drawable.demo_accessory
        else -> null
    }

    /**
     * Maps category name to its demo illustration asset key.
     */
    fun keyForCategory(category: String): String? = when (category.trim().lowercase()) {
        "switches" -> KEY_SWITCH
        "sockets" -> KEY_SOCKET
        "mcbs" -> KEY_MCB
        "rccbs" -> KEY_RCCB
        "wires" -> KEY_WIRE
        "fan regulators" -> KEY_FAN_REGULATOR
        "distribution boards" -> KEY_DISTRIBUTION_BOARD
        "extension boards" -> KEY_EXTENSION_BOARD
        "led lights" -> KEY_LED_BULB
        "modular plates" -> KEY_MODULAR_PLATE
        "bell switches" -> KEY_BELL_SWITCH
        "electrical accessories" -> KEY_ACCESSORY
        else -> null
    }

    /**
     * Deterministically assigns a `demo://<key>` reference for ~80% of synthetic products
     * and returns `null` for ~20% (`id % 5 == 0`) so fallback icons are genuinely visible
     * and testable across Search, Saved, and Product Details.
     */
    fun demoReferenceForProduct(id: Long, category: String): String? {
        if (id % 5L == 0L) return null
        val key = keyForCategory(category) ?: return null
        return "${ProductImageResolver.DEMO_SCHEME}$key"
    }

    /**
     * Runtime fallback key provider used only for local synthetic demo products
     * where `thumbnail_url` / `image_url` are initially NULL. Backend-synced products
     * (`isDemo = false`) never fall back to synthetic local illustrations.
     */
    fun fallbackKeyForDemoProduct(product: Product): String? {
        if (!product.isDemo) return null
        if (product.id % 5L == 0L) return null
        return keyForCategory(product.category)
    }
}
