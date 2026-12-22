// Shopping.kt — Smart Shopping: turns what we know about a vehicle into a
// retailer search, e.g. "OEM 04152-YZZA1 oil filter" or "255/35R19 tires".
//
// Retailers (names, search addresses, enabled, future affiliate settings)
// and "what to buy" for each maintenance type come from the shared catalog
// (assets/catalog.json), never from code.  The rules are IDENTICAL to the
// web app's web/js/shopping.js; both are tested against the same cases
// (catalog/shopping_tests.json):
//   * the FIRST search template whose information is all known is used, so
//     exact part numbers beat descriptions;
//   * nothing is invented: a template needing a missing spec is skipped;
//   * a reminder type with no entry in the catalog has no shopping action.
// Searches only OPEN the retailer's own app or website; nothing is sent.
package com.ratchetwrench.app.domain

/** What the search builder needs to know about one vehicle. */
data class ShopContext(
    val year: Int?, val make: String, val model: String,
    val specs: Map<String, String>,
    /** Saved parts: (type_key, part_number, updated_at). */
    val parts: List<Triple<String, String, String>>,
)

/** The vehicle as retailer links need it. */
data class ShopVehicle(val year: Int?, val make: String, val model: String)

/** One thing to buy.  [partNumber] and [vehicle] are for retailers that can't take free text (RockAuto's part-number search / vehicle page). */
data class ShopItem(val label: String, val query: String, val exact: Boolean, val hint: String?,
                    val partNumber: String? = null, val vehicle: ShopVehicle? = null)

/** What a retailer link needs besides the search text. */
data class ShopTarget(val partNumber: String? = null, val vehicle: ShopVehicle? = null)

/** A shopping-list line worked out from a reminder (what's KNOWN, never guessed). */
data class ListLine(val description: String, val part_number: String, val spec: String, val type_key: String)

/** What went into a filled template (for shopping-list lines). */
class Used { var partNumber = ""; val specs = mutableListOf<String>() }

object Shopping {
    private val placeholderRe = Regex("""\{([^}]+)\}""")
    private val numberRe = Regex("""\d+(?:\.\d+)?""")
    private val exactRe = Regex("""\{(spec|part):""")

    /** The vehicle as retailer links need it, or null without a make. */
    fun vehicleOf(c: ShopContext): ShopVehicle? =
        if (c.make.isBlank()) null else ShopVehicle(c.year, c.make.trim(), c.model.trim())

    fun yearMakeModel(c: ShopContext): String? {
        if (c.make.isBlank() || c.model.isBlank()) return null
        return listOfNotNull(c.year?.toString(), c.make.trim(), c.model.trim()).joinToString(" ")
    }

    private fun partNumber(c: ShopContext, type: String): String? =
        c.parts.filter { it.first == type && it.second.isNotBlank() }.maxByOrNull { it.third }?.second?.trim()

    private fun placeholder(name: String, c: ShopContext): String? {
        if (name == "ymm") return yearMakeModel(c)
        val kind = name.substringBefore(':')
        val rest = name.substringAfter(':', "")
        val key = rest.substringBefore('|')
        val filter = rest.substringAfter('|', "")
        return when (kind) {
            "part" -> partNumber(c, key)
            "spec" -> {
                val raw = c.specs[key]?.trim().orEmpty()
                when {
                    raw.isEmpty() -> null
                    filter == "inches" -> numberRe.find(raw)?.value
                    else -> raw
                }
            }
            else -> null
        }
    }

    /** Fill one template; null if any of its information is missing.
     *  [used] (optional) collects the part number / specs that went in. */
    fun fill(template: String, c: ShopContext, used: Used? = null): String? {
        var missing = false
        val out = placeholderRe.replace(template) { m ->
            val name = m.groupValues[1]
            val v = placeholder(name, c) ?: run { missing = true; return@replace "" }
            if (used != null && name.startsWith("part:")) used.partNumber = v
            if (used != null && name.startsWith("spec:")) {
                val key = name.removePrefix("spec:").substringBefore('|')
                // "..._part" specs hold an OEM part number; other specs are kept as written ("26 in").
                if (key.endsWith("_part")) used.partNumber = v else used.specs += c.specs[key].orEmpty().trim()
            }
            v
        }
        return if (missing) null else out.replace(Regex("""\s+"""), " ").trim()
    }

    /** What to shop for a maintenance type (empty = no shopping action). */
    fun itemsFor(typeKey: String, c: ShopContext, catalog: CatalogData): List<ShopItem> {
        val recipe = catalog.shopping[typeKey] ?: return emptyList()
        val seen = mutableSetOf<String>()
        val items = mutableListOf<ShopItem>()
        for (item in recipe) {
            for (t in item.queries) {
                val used = Used()
                val q = fill(t, c, used) ?: continue
                if (seen.add(q)) {
                    // A tip only when the search had to fall back to a general description.
                    val exact = exactRe.containsMatchIn(t)
                    items += ShopItem(item.label, q, exact, if (!exact) item.needs else null, used.partNumber.ifEmpty { null }, vehicleOf(c))
                }
                break
            }
        }
        return items
    }

    /** Shopping-list lines for a reminder (same rules as web listItemsFor). */
    fun listItemsFor(typeKey: String, name: String, c: ShopContext, catalog: CatalogData): List<ListLine> {
        val recipe = catalog.shopping[typeKey] ?: return listOf(ListLine(name, "", "", typeKey))
        return recipe.map { item ->
            item.queries.firstNotNullOfOrNull { t ->
                val used = Used()
                fill(t, c, used)?.let { ListLine(item.label, used.partNumber, used.specs.joinToString(" / "), typeKey) }
            } ?: ListLine(item.label, "", "", typeKey)
        }
    }

    /** Search text for a shopping-list line: part number, else spec + description, else vehicle + description. */
    fun listItemQuery(description: String, partNumber: String, spec: String, c: ShopContext?): Pair<String, Boolean> {
        val what = description.trim()
        val pn = partNumber.trim()
        if (pn.isNotEmpty()) return "$pn $what".trim() to true
        val sp = spec.trim()
        if (sp.isNotEmpty()) return "$sp $what".trim() to true
        val ymm = c?.let { yearMakeModel(it) }
        return (if (ymm != null) "$ymm $what" else what) to false
    }

    /** Search text for one saved part: the exact part number when there is one. */
    fun partQuery(partNumber: String, name: String, typeLabel: String, c: ShopContext): Pair<String, Boolean> {
        val number = partNumber.trim()
        if (number.isNotEmpty()) return number to true
        val what = name.trim().ifEmpty { typeLabel }
        val ymm = yearMakeModel(c)
        return (if (ymm != null) "$ymm $what" else what) to false
    }

    /** Same encoding as JavaScript's encodeURIComponent, so links match the web app exactly. */
    fun encode(text: String): String = buildString {
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val ch = (b.toInt() and 0xff).toChar()
            if (ch.isLetterOrDigit() && ch.code < 128 || ch in "-_.!~*'()") append(ch)
            else append('%').append("%02X".format(b.toInt() and 0xff))
        }
    }

    // Affiliate links: applied ONLY here, after the search text is final, so a
    // commission can never change what is searched for or suggested.  Same
    // rules as web/js/shopping.js (shared cases in catalog/shopping_tests.json).
    /** Is an affiliate link used for this retailer on this platform (web | desktop | android)? */
    fun affiliateOn(r: Retailer, platform: String?, allowed: Boolean = true): Boolean {
        val a = r.affiliate
        if (!allowed || platform == null || !a.enabled || platform !in a.platforms) return false
        return if (a.method == "wrap") a.wrap.startsWith("https://") && "{url}" in a.wrap
        else a.params.isNotEmpty() && a.params.values.all { it.isNotBlank() }
    }

    // Retailers that can't take free text (RockAuto).  A retailer in the catalog may have a part_search_url (takes an
    // OEM / maker PART NUMBER, {q}) and a catalog_url (base of the vehicle's page: <base><make>,<year>[,<model>]);
    // search_url is then only its home page.  Link priority: the exact part number, else the vehicle's page (needs a
    // make AND a year), else the home page.  Retailers with neither field are searched with the text, as always.
    // Same rules as web/js/shopping.js (shared cases in catalog/shopping_tests.json).
    private val partNumberRe = Regex("""^(?=.*\d)[A-Za-z0-9][A-Za-z0-9\-./]{3,29}$""")
    private val whitespaceRe = uRegex("""\s+""")
    private val notSlugRe = Regex("""[^a-z0-9+.\-]""")

    /** Text that is a single part number (typed into the search box), else null. */
    fun asPartNumber(text: String?): String? = text?.trim()?.takeIf { partNumberRe.matches(it) }

    private fun partNumberFor(query: String, target: ShopTarget?): String? =
        target?.partNumber?.trim()?.takeIf { it.isNotEmpty() } ?: asPartNumber(query)

    /** RockAuto-style spelling: lower case, spaces as "+", only letters, digits and + . - */
    fun slug(text: String?): String = (text ?: "").trim().lowercase(java.util.Locale.ROOT).replace(whitespaceRe, "+").replace(notSlugRe, "")

    /** Which kind of address this will be: "search" (ordinary), "part", "vehicle" or "home". */
    fun searchKind(r: Retailer, query: String, target: ShopTarget? = null): String {
        if (r.part_search_url.isEmpty() && r.catalog_url.isEmpty()) return "search"
        if (r.part_search_url.isNotEmpty() && partNumberFor(query, target) != null) return "part"
        if ("{q}" in r.search_url) return "search" // e.g. Partzilla: words work too
        val v = target?.vehicle
        if (r.catalog_url.isNotEmpty() && v != null && slug(v.make).isNotEmpty() && (v.year ?: 0) != 0) return "vehicle"
        return "home"
    }

    /** The ordinary search address — exactly what was asked for, no tracking. */
    fun searchUrl(r: Retailer, query: String, target: ShopTarget? = null): String = when (searchKind(r, query, target)) {
        "part" -> r.part_search_url.replace("{q}", encode(partNumberFor(query, target)!!))
        "vehicle" -> {
            val v = target!!.vehicle!!
            r.catalog_url + listOf(slug(v.make), v.year.toString(), slug(v.model)).filter { it.isNotEmpty() }.joinToString(",")
        }
        "home" -> r.search_url
        else -> r.search_url.replace("{q}", encode(query))
    }

    /** The one-line explanation shown under a retailer's button when its address isn't a plain search (or null). */
    fun searchNote(r: Retailer, query: String, target: ShopTarget? = null): String? = r.notes[searchKind(r, query, target)]

    /** The address a retailer button opens (ordinary unless an approved affiliate set-up applies here). */
    fun retailerUrl(r: Retailer, query: String, platform: String? = null, allowed: Boolean = true, target: ShopTarget? = null): String {
        val plain = searchUrl(r, query, target)
        if (!affiliateOn(r, platform, allowed)) return plain
        if (r.affiliate.method == "wrap") return r.affiliate.wrap.replace("{url}", encode(plain))
        return plain + (if ('?' in plain) "&" else "?") + r.affiliate.params.entries.joinToString("&") { (k, v) -> encode(k) + "=" + encode(v.trim()) }
    }

    /** Retailers to offer: enabled in the catalog and not turned off on this phone, preferred first. */
    fun activeRetailers(catalog: CatalogData, disabled: Set<String>, preferred: String?): List<Retailer> =
        catalog.retailers.filter { it.enabled && it.key !in disabled }.sortedBy { if (it.key == preferred) 0 else 1 }

    /**
     * The stores for one vehicle: a store with "kinds" in the catalog is only offered for those (car | motorcycle).
     * [kind] unknown (an item for no vehicle) = every store.
     */
    fun retailersFor(catalog: CatalogData, kind: String?, disabled: Set<String>, preferred: String?): List<Retailer> =
        activeRetailers(catalog, disabled, preferred).filter { kind.isNullOrEmpty() || it.kinds.isEmpty() || kind in it.kinds }

    /** Stores in their groups ("car", "motorcycle", "general"), the specialists first, no empty groups. */
    fun storeGroups(stores: List<Retailer>): List<Pair<String, List<Retailer>>> =
        listOf("car", "motorcycle", "general").map { g -> g to stores.filter { (it.kinds.singleOrNull() ?: "general") == g } }.filter { it.second.isNotEmpty() }
}
