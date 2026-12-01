// AlphaGraphLabels.kt — where each node's name goes on the knowledge graph (issue #16): the same rules as web/js/alpha/graph-labels.js.
//
// Every node should be named.  Labels are placed in priority order (the selected node first, then its neighbours, vehicle, systems, shops,
// components, parts, records, the rest).  For each one: the full name at full size, then smaller type (down to about 70%), then a shorter
// name; for each of those, eight spots around the bubble (below, above, right, left, then the four corners).  A spot is taken only if it is
// inside the frame and overlaps no bubble and no label already placed.  A node with no free spot stays unnamed (zoom in or select it),
// except the selected node, which is always named.  All values are screen pixels.
package com.ratchetwrench.app.domain.alpha

class LabelItem(val id: String, val x: Float, val y: Float, val r: Float, val kind: String, val text: String, val short: String, val prio: Int, val force: Boolean = false)

/** Where a node's name is drawn: an offset of the text anchor from the node centre, the anchor (-1 left edge, 0 centre, 1 right edge) and the text size. */
class LabelSpot(val text: String, val dx: Float, val dy: Float, val align: Int, val size: Float)

class LabelResult(val spots: Map<String, LabelSpot>, val boxes: List<FloatArray>, val owner: List<String?>) {
    fun hits(b: FloatArray, self: String): Boolean {
        for (i in boxes.indices) { if (owner[i] == self) continue; val q = boxes[i]; if (b[0] < q[2] && b[2] > q[0] && b[1] < q[3] && b[3] > q[1]) return true }
        return false
    }
}

object GraphLabels {
    val SIZE_STEPS = floatArrayOf(1f, 0.88f, 0.78f, 0.68f)
    private const val GAP = 3f

    fun place(items: List<LabelItem>, w: Float, h: Float, measure: (String, Float) -> Float, base: (String) -> Float): LabelResult {
        val boxes = ArrayList<FloatArray>(); val owner = ArrayList<String?>()
        fun hits(b: FloatArray, self: String): Boolean {
            for (i in boxes.indices) { if (owner[i] == self) continue; val q = boxes[i]; if (b[0] < q[2] && b[2] > q[0] && b[1] < q[3] && b[3] > q[1]) return true }
            return false
        }
        for (it in items) { val r = it.r + 2; boxes.add(floatArrayOf(it.x - r, it.y - r, it.x + r, it.y + r)); owner.add(it.id) }
        val out = HashMap<String, LabelSpot>()
        for (it in items.sortedWith(compareBy<LabelItem> { it.prio }.thenBy { it.id })) {
            var chosen: LabelSpot? = null
            search@ for (step in SIZE_STEPS) for (text in listOf(it.text, it.short).distinct()) {
                val fs = base(it.kind) * step; val tw = measure(text, fs); val th = fs * 1.2f; val r = it.r; val c = r * 0.7f
                // (box left, box top) and the spot
                val spots = listOf(
                    floatArrayOf(it.x - tw / 2, it.y + r + GAP) to LabelSpot(text, 0f, r + GAP + fs * 0.95f, 0, fs),
                    floatArrayOf(it.x - tw / 2, it.y - r - GAP - th) to LabelSpot(text, 0f, -r - GAP - fs * 0.25f, 0, fs),
                    floatArrayOf(it.x + r + GAP, it.y - th / 2) to LabelSpot(text, r + GAP, fs * 0.35f, -1, fs),
                    floatArrayOf(it.x - r - GAP - tw, it.y - th / 2) to LabelSpot(text, -r - GAP, fs * 0.35f, 1, fs),
                    floatArrayOf(it.x + c + GAP, it.y + c + GAP) to LabelSpot(text, c + GAP, c + GAP + fs * 0.95f, -1, fs),
                    floatArrayOf(it.x - c - GAP - tw, it.y + c + GAP) to LabelSpot(text, -c - GAP, c + GAP + fs * 0.95f, 1, fs),
                    floatArrayOf(it.x + c + GAP, it.y - c - GAP - th) to LabelSpot(text, c + GAP, -c - GAP - fs * 0.25f, -1, fs),
                    floatArrayOf(it.x - c - GAP - tw, it.y - c - GAP - th) to LabelSpot(text, -c - GAP, -c - GAP - fs * 0.25f, 1, fs))
                for ((tl, spot) in spots) {
                    val box = floatArrayOf(tl[0], tl[1], tl[0] + tw, tl[1] + th)
                    if (box[0] < 0 || box[2] > w || box[1] < 0 || box[3] > h) continue
                    if (!it.force && hits(box, it.id)) continue
                    boxes.add(box); owner.add(null); chosen = spot; break@search
                }
            }
            if (chosen == null && it.force) { val fs = base(it.kind); chosen = LabelSpot(it.text, 0f, it.r + GAP + fs * 0.95f, 0, fs) }
            chosen?.let { s -> out[it.id] = s }
        }
        return LabelResult(out, boxes, owner)
    }
}
