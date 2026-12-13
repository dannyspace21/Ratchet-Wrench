// Documents.kt — which saved files are the vehicle's Owner's Manual, Service Schedule and Warranty (issues #116, #117),
// and whether each is imported.  IDENTICAL rules to web/js/documents.js:
//   * a file is used for the Warranty when a saved coverage came from it, and for the Service Schedule when a schedule
//     document was read from it;
//   * a PDF is the Owner's Manual unless it is only a warranty booklet or a separate maintenance guide;
//   * deleting a file never deletes what was saved from it: the schedule and warranty stay, and say that their
//     document was deleted ("gone").
package com.ratchetwrench.app.domain

/** The fields of a saved file the rules need.  hasFile: its file is on the computer or on this phone. */
data class DocFile(val id: String, val category: String, val contentType: String, val caption: String, val createdAt: String,
                   val hasFile: Boolean, val deleted: Boolean = false)

/** A schedule document (read from a file, or not). */
data class DocSchedule(val id: String, val attachmentId: String?, val docType: String, val inUse: Boolean, val deleted: Boolean = false)

/** What is imported for a vehicle.  manual: the newest Owner's Manual file. */
data class Imported(val manual: DocFile?, val schedule: Boolean, val warranty: Boolean, val goneSchedule: Boolean, val goneWarranty: Boolean)

object Documents {
    private val NOT_MANUAL_DOC = setOf("maintenance_guide", "service_book", "supplement")
    // What a file was added as starts its caption ("Service schedule (from host) https://…").
    private val NOT_MANUAL_CAPTION = Regex("^(Warranty booklet|Service schedule|Maintenance document)\\b")

    /** {file id: set of "manual" | "schedule" | "warranty"}.  warrantyFrom: the attachment ids saved coverages came from. */
    fun uses(files: List<DocFile>, docs: List<DocSchedule>, warrantyFrom: List<String?>): Map<String, Set<String>> {
        val out = LinkedHashMap<String, Set<String>>()
        for (a in files.filter { !it.deleted }) {
            val u = LinkedHashSet<String>()
            if (warrantyFrom.any { it == a.id }) u += "warranty"
            val mine = docs.filter { !it.deleted && it.attachmentId == a.id }
            if (mine.isNotEmpty()) u += "schedule"
            val guideOnly = mine.isNotEmpty() && mine.all { it.docType in NOT_MANUAL_DOC }
            val bookletOnly = "warranty" in u && mine.isEmpty()
            if (a.category == "manual" && a.contentType == "application/pdf" && !guideOnly && !bookletOnly &&
                !(NOT_MANUAL_CAPTION.containsMatchIn(a.caption) && mine.none { it.docType == "owners_manual" })) u += "manual"
            out[a.id] = u
        }
        return out
    }

    /** acceptedDocIds: the schedule documents that have at least one accepted line. */
    fun imported(files: List<DocFile>, docs: List<DocSchedule>, acceptedDocIds: Set<String>, warrantyFrom: List<String?>): Imported {
        val u = uses(files, docs, warrantyFrom)
        fun withFile(id: String) = files.any { !it.deleted && it.id == id && it.hasFile }
        val manual = files.filter { !it.deleted && it.hasFile && u[it.id]?.contains("manual") == true }.maxByOrNull { it.createdAt }
        val used = docs.filter { !it.deleted && it.inUse && it.id in acceptedDocIds }
        return Imported(
            manual = manual,
            schedule = used.isNotEmpty(),
            warranty = warrantyFrom.isNotEmpty(),
            goneSchedule = used.isNotEmpty() && used.all { it.attachmentId != null && !withFile(it.attachmentId) },
            goneWarranty = warrantyFrom.isNotEmpty() && warrantyFrom.all { it != null && !withFile(it) },
        )
    }

    /** A file's name in lists: its caption without the link, named for what it was added as.  Files saved before 2.5.3 were all
     *  called "Owner's manual (from …)" even when added as the Service Schedule or the Warranty, and "Maintenance document" is the
     *  old name of a schedule: both are shown as what the file is used for.  u: the file's uses (from uses()).  Same as web docName. */
    fun name(caption: String, originalName: String, u: Set<String>?): String {
        var t = ManualFiles.title(caption.trim()).takeIf { caption.isNotBlank() } ?: ""
        val usedAs = if (u != null && "manual" !in u) (if ("schedule" in u) "Service schedule" else if ("warranty" in u) "Warranty booklet" else null) else null
        if (usedAs != null && t.startsWith("Owner's manual")) t = usedAs + t.removePrefix("Owner's manual")
        if (t.startsWith("Maintenance document")) t = "Service schedule" + t.removePrefix("Maintenance document")
        return t.ifBlank { originalName }.ifBlank { "File" }
    }
}
