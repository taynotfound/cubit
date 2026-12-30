package com.cubit.game

/**
 * Four short practice cubes, one for each special arrow, so a bomb, a two-way arrow, a wormhole and a hydra are each met
 * alone and on a small cube before they turn up together on an 11×11. Practice like the tutorial: Zen rules, nothing
 * saved, nothing sent to the board. Each cube is an ordinary small one with only that lesson's specials laid on.
 *
 * The campaign plays them too, one before each level from the second on (see [due]). A new kind of arrow goes at the end:
 * players already past its level then get its cube before their next one.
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
        "An arrow keeps its heading through a wormhole, so what blocks it may be on the far side of the cube. Hold the arrow and its way out shows through the cube."),
    HYDRA("Hydra arrows", "Striped, two heads: needs both ways clear", 5, 3508,
        "An arrow with a stripe has two heads, and both want to leave. It only goes when both ways out are clear.",
        "Hold a striped arrow to see both its ways. Clear what's red, then send it off.",
        "A hydra leaves when both its ways are clear, and one blocked side is enough to stop it. Hold one before you tap. Hydra mode has cubes full of them.");

    /** [titleEn] goes into the round's label, which is kept in English; these are what a screen shows. */
    val title get() = tr(titleEn)
    val about get() = tr(aboutEn)
    val coach get() = tr(coachEn)
    val afterFirst get() = tr(afterFirstEn)
    val learnt get() = tr(learntEn)

    /** The plain cube the lesson is built on. Small, so the special arrows are easy to find. The seeds were picked
     *  by hand: two bombs that take nine arrows each, two arrows that back out from the start, a pink arrow whose way
     *  out leads through a ring, a half-blocked hydra in the pink arrow's way. */
    val spec get() = LevelSpec(n, 5, seed, special = false)

    /** [base] (this lesson's [spec], generated) with only this lesson's special arrows on it. Always solvable: bombs
     *  and second heads only ever free arrows, and [wormholesFor] and [hydrasFor] never leave a cube blocked. */
    fun build(base: Puzzle): Puzzle {
        val arrows = base.paths.size
        return when (this) {
            BOMBS -> Puzzle(base.cube, base.paths, base.dirs, base.target, bombs = BooleanArray(arrows) { it > 0 && it % 8 == 2 })
            TWO_WAY -> Puzzle(base.cube, base.paths, base.dirs, base.target, twoWay = BooleanArray(arrows) { it > 0 && it % 6 == 1 })
            WORMHOLES -> Puzzle(base.cube, base.paths, base.dirs, base.target, warp = wormholesFor(base, seed))
            HYDRA -> hydrasFor(base, seed)
        }
    }

    /** The lesson after this one, or null after the last. */
    val next get() = entries.getOrNull(ordinal + 1)

    /** The campaign level this lesson comes before. */
    val level get() = ordinal + 2

    companion object {
        /** The lesson to play before campaign level [level], or null. [met]: names of the ones already known. Hydra mode
         *  needs its own at once, whatever the level; [plain] cubes have no special arrows to learn. */
        fun due(level: Int, met: Set<String>, plain: Boolean, hydraMode: Boolean): Lesson? = entries.firstOrNull {
            it.name !in met && (it == HYDRA && hydraMode || !plain && level >= it.level)
        }
    }
}
