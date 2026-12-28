package com.jayesh.voltdex.data.local

import androidx.sqlite.db.SimpleSQLiteQuery
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption

/**
 * Builds parameterized SQLite queries for filtered, sorted, and paginated product search.
 * Preserves existing FTS4 MATCH behavior and default ordering across the complete dataset.
 * Excludes retired products and products of deactivated companies.
 */
object ProductFilterQueryBuilder {

    fun buildCountQuery(ftsQuery: String, filter: SearchFilter): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val sql = buildString {
            append("SELECT COUNT(*) ")
            appendFromAndWhere(this, ftsQuery, filter, args)
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun buildPageQuery(
        ftsQuery: String,
        filter: SearchFilter,
        limit: Int,
        offset: Int
    ): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val sql = buildString {
            append(
                """
                SELECT p.id,
                       p.company_id,
                       c.name AS company_name,
                       c.active AS company_active,
                       p.product_name,
                       p.product_code,
                       p.category,
                       p.series,
                       p.description,
                       p.colour,
                       p.current_rating,
                       p.voltage,
                       p.module_count,
                       p.price_paise,
                       p.price_type,
                       p.packing_quantity,
                       p.unit,
                       p.last_updated_timestamp,
                       p.thumbnail_url,
                       p.image_url,
                       p.image_version,
                       p.remote_id,
                       p.active,
                       p.is_demo,
                       p.catalogue_version
                """.trimIndent()
            )
            append(' ')
            appendFromAndWhere(this, ftsQuery, filter, args)
            append(' ')
            append(orderByClause(filter.sortOption))
            append(" LIMIT ? OFFSET ?")
            args.add(limit)
            args.add(offset)
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    private fun appendFromAndWhere(
        builder: StringBuilder,
        ftsQuery: String,
        filter: SearchFilter,
        args: MutableList<Any>
    ) {
        val conditions = ArrayList<String>()

        if (ftsQuery.isNotEmpty()) {
            // CROSS JOIN pins SQLite's join order to evaluate FTS4 MATCH before products/companies filters.
            builder.append(
                "FROM products_fts fts " +
                    "CROSS JOIN products p ON p.id = fts.rowid " +
                    "CROSS JOIN companies c ON c.id = p.company_id"
            )
            conditions.add("products_fts MATCH ?")
            args.add(ftsQuery)
        } else {
            builder.append(
                "FROM products p " +
                    "INNER JOIN companies c ON c.id = p.company_id"
            )
        }

        conditions.add("p.active = 1")
        conditions.add("c.active = 1")

        filter.companyId?.let {
            conditions.add("p.company_id = ?")
            args.add(it)
        }
        filter.category?.let {
            conditions.add("p.category = ?")
            args.add(it)
        }
        filter.colour?.let {
            conditions.add("p.colour = ?")
            args.add(it)
        }
        filter.effectiveMinPricePaise?.let {
            conditions.add("p.price_paise >= ?")
            args.add(it)
        }
        filter.effectiveMaxPricePaise?.let {
            conditions.add("p.price_paise <= ?")
            args.add(it)
        }

        builder.append(" WHERE ")
        builder.append(conditions.joinToString(" AND "))
    }

    private fun orderByClause(sortOption: SortOption): String = when (sortOption) {
        SortOption.DEFAULT -> "ORDER BY p.id ASC"
        SortOption.PRICE_LOW_TO_HIGH -> "ORDER BY p.price_paise ASC, p.id ASC"
        SortOption.PRICE_HIGH_TO_LOW -> "ORDER BY p.price_paise DESC, p.id ASC"
        SortOption.NAME_ASC -> "ORDER BY p.product_name ASC, p.id ASC"
    }
}
