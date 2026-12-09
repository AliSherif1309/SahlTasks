package com.sahl.tasks

import org.json.JSONObject

internal data class UnionCatalogEntry(
    val name: String,
    val packageNames: List<String>,
    val repo: String,
    val labelEn: String,
    val labelAr: String,
    val order: Int
) {
    fun label(language: String) = if (language == "ar") labelAr else labelEn
}

internal fun parseUnionCatalog(text: String): List<UnionCatalogEntry> {
    val catalog = JSONObject(text)
    return catalog.keys().asSequence().map { name ->
        val app = catalog.getJSONObject(name)
        val packages = app.getJSONArray("packageNames")
        UnionCatalogEntry(
            name,
            List(packages.length(), packages::getString),
            app.getString("repo"),
            app.getString("labelEn"),
            app.getString("labelAr"),
            app.getInt("order")
        )
    }.toList()
}
