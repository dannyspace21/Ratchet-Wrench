# Knowledge graph layout: assessment and decision (issue #16, owner request "the knowledge graph still sucks")

The graph must feel like exploring a connected record (the OpenCTI idea): open something and the picture makes room for it, nothing jumps, and you never tidy up by hand. This compares the options and records the choice (see DECISIONS D95).

| | Current custom (one-shot) | G6 (AntV) | Cytoscape.js + fCoSE | Improved incremental custom (chosen) |
|---|---|---|---|---|
| Web fit | works, no build step | needs a bundle; 11 dependencies | needs a bundle; fCoSE + cose-base + layout-base | works, no build step, CSP `script-src 'self'` unchanged |
| Android (Compose) | works | no: WebView or a port | no: WebView or a port | works: same algorithm in Kotlin |
| Incremental expansion | no (recomputed each time) | yes (combos, animated layouts) | expand/collapse extension; fCoSE is one-shot (can start from current positions, can fix nodes) | yes, by design |
| Collision | after-pass | yes | yes | spatial-grid pass every step |
| Animation / settling | none | yes | animation of a finished layout | persistent, cooling, stops |
| Licence | own | MIT | MIT (all three packages) | own |
| Size | ~0 | ~1.35 MB raw / ~380 KB gz | ~750 KB raw / ~200 KB gz | ~15 KB |
| Maintenance | ours | upstream churn, major versions | stable but two packages to track | ours, two small files kept in step by shared property tests |

Recommendation (taken): improve the custom layout and write it once, identically, in JavaScript and Kotlin. A library would fix the web only and leave the phone (where the owner tests) with a different graph; a WebView would split behaviour and break the shared-test approach. The cost is that the algorithm is ours to maintain, which the property tests (no overlap, locality, repeatability, pinning, settling, speed at about 12 / 50 / 150 / 300 nodes) are there to protect.

Revisit if: the graph needs many thousands of nodes (then use a library on the web and a native engine on the phone), or if the property tests start to need constant tuning.
