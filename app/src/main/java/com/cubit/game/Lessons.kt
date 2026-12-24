package com.cubit.game

/**
 * Three short practice cubes, one for each special arrow, so a bomb, a two-way arrow and a wormhole are each met
 * alone and on a small cube before they turn up together on an 11×11. Practice like the tutorial: Zen rules, nothing
 * saved, nothing sent to the board. Each cube is an ordinary small one with only that lesson's specials laid on.
 */
enum class Lesson(val titleEn: String, private val aboutEn: String, private val n: Int, private val seed: Long,
                  private val coachEn: String, private val afterFirstEn: String, private val learntEn: String) {
    BOMBS("Bombs", "An orange core takes its neighbours along", 5, 3122,
        "The arrows with an orange core are bombs. Send one off and every arrow touching it goes with it.",
        "Look for a bomb in a crowded spot: one tap can open up a whole side.",
        "A bomb clears every arrow touching it, and a bomb caught in the blast goes off too. They never take the pink arrow's win away: use them to open up a crowded side."),
    TWO_WAY("Two-way arrows", "Two heads: it leaves either way", 5, 3222,
        "An arrow with two heads can leave either way. If its front is blocked, it backs out tail first.",
        "A two-way arrow only bumps when both of its ways are blocked.",
        "A two-way arrow leaves head first if it can and tail first if it can't. Hold one to see which way it will go."),
    WORMHOLES("Wormholes", "A ring leads straight through the cube", 6, 3333,
        "A coloured ring is a wormhole. An arrow that reaches it dives through the cube and comes out of the same-coloured ring on the far side.",
        "Hold an arrow to see its whole way out, through the ring and on. Hold a ring to see where it leads.",
        "An arrow keeps its heading through a wormhole, so what blocks it may be on the far side of the cube. Hold the arrow and its way out shows through the cube.");

    /** [titleEn] goes into the round's label, which is kept in English; these are what a screen shows. */
    val title get() = tr(titleEn)
    val about get() = tr(aboutEn)
    val coach get() = tr(coachEn)
    val afterFirst get() = tr(afterFirstEn)
    val learnt get() = tr(learntEn)

    /** The plain cube the lesson is built on. Small, so the special arrows are easy to find. The seeds were picked
     *  by hand: two bombs that take nine arrows each, two arrows that back out from the start, a pink arrow whose way
     *  out leads through a ring. */
    val spec get() = LevelSpec(n, 5, seed, special = false)

    /** [base] (this lesson's [spec], generated) with only this lesson's special arrows on it. Always solvable: bombs
     *  and second heads only ever free arrows, and [wormholesFor] takes back any ring that would block the cube. */
    fun build(base: Puzzle): Puzzle {
        val arrows = base.paths.size
        return when (this) {
            BOMBS -> Puzzle(base.cube, base.paths, base.dirs, base.target, bombs = BooleanArray(arrows) { it > 0 && it % 8 == 2 })
            TWO_WAY -> Puzzle(base.cube, base.paths, base.dirs, base.target, twoWay = BooleanArray(arrows) { it > 0 && it % 6 == 1 })
            WORMHOLES -> Puzzle(base.cube, base.paths, base.dirs, base.target, warp = wormholesFor(base, seed))
        }
    }

    /** The lesson after this one, or null after the last. */
    val next get() = entries.getOrNull(ordinal + 1)
}
