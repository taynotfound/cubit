package com.cubit.game

/**
 * Shapes that aren't a plain cube: boxes with three different edges, and cubes with a picture left blank on every
 * side. They keep every rule of the game. They are only played on this phone: the board's server builds plain cubes,
 * so a round on one is never ranked, kept with the best runs or shared as a challenge.
 */
class Form(val key: String, private val titleEn: String, private val aboutEn: String, val maxLen: Int,
           /** Cells along x, y and z. */
           val dims: IntArray,
           /** What every side shows, 8×8: '#' stays blank and is painted, '.' is ordinary cube. */
           val picture: List<String>? = null) {
    val title get() = tr(titleEn)
    val about get() = tr(aboutEn)
    /** As a round's label, which is kept in English. */
    val label get() = "Shape · $titleEn"
    val longest get() = dims.max()
    val shortest get() = dims.min()
    /** The [k]th puzzle on this shape: the same for everyone who plays that far. */
    fun spec(k: Int) = LevelSpec(longest, maxLen, key.hashCode() * 7_919L + k * 104_729L, special = false, form = key)

    companion object {
        private fun cube(n: Int) = intArrayOf(n, n, n)
        val BOXES = listOf(
            Form("tile", "Tile", "Flat and wide. Most of it is front and back.", 8, intArrayOf(12, 12, 4)),
            Form("tower", "Tower", "Tall and thin. Up is a long way out.", 10, intArrayOf(6, 16, 6)),
            Form("brick", "Brick", "Twice as long as it is high.", 9, intArrayOf(14, 7, 7)),
            Form("plank", "Plank", "Three edges, three lengths.", 10, intArrayOf(16, 4, 9)),
        )
        val PICTURES = listOf(
            Form("heart", "Heart", "On every side, including the bad one.", 9, cube(12), listOf(
                ".##..##.", "########", "########", "########", ".######.", "..####..", "...##...", "........")),
            Form("cat", "Cat", "It sits where you want to go. As cats do.", 9, cube(12), listOf(
                "#......#", "##....##", "########", "#.####.#", "########", "###..###", ".######.", "..####..")),
            Form("ghost", "Ghost", "Boo. The arrows go around it.", 9, cube(12), listOf(
                "..####..", ".######.", "#..##..#", "#..##..#", "########", "########", "########", "#.#..#.#")),
            Form("smile", "Smile", "Looks at you from all six sides.", 9, cube(12), listOf(
                "..####..", ".######.", "##.##.##", "########", "#.####.#", "##....##", ".######.", "..####..")),
            Form("tree", "Tree", "Watered daily.", 9, cube(12), listOf(
                "...##...", "..####..", "..####..", ".######.", ".######.", "########", "...##...", "...##...")),
            Form("star", "Star", "Everyone gets one. No strings attached.", 9, cube(12), listOf(
                "...##...", "...##...", "########", ".######.", "..####..", ".######.", ".##..##.", "#......#")),
            Form("rocket", "Rocket", "Also leaves in one direction only.", 9, cube(12), listOf(
                "...##...", "..####..", "..#..#..", "..####..", "..####..", ".######.", "##.##.##", "#..##..#")),
            Form("duck", "Duck", "Rubber. Doesn't help, but watches.", 9, cube(12), listOf(
                "..###...", ".#.###..", "######..", "..####.#", "..######", ".#######", ".######.", "..####..")),
        )
        val ALL = BOXES + PICTURES
        fun of(key: String) = ALL.firstOrNull { it.key == key }
    }
}

/** The way up and to the right on each face, as you'd look at it from outside with the cube upright: which way round a
 *  picture goes. The top and the bottom are read from the front. */
private val PICTURE_UP = intArrayOf(2, 2, 5, 4, 2, 2)
private val PICTURE_RIGHT = intArrayOf(5, 4, 0, 0, 0, 1)

/** The cells of [cube] that [picture] leaves blank: it sits in the middle of every face. */
fun blanksOf(cube: Cube, picture: List<String>): BooleanArray = BooleanArray(cube.size) { c ->
    fun along(d: Int) = cube.px[c] * DX[d] + cube.py[c] * DY[d] + cube.pz[c] * DZ[d]
    val f = cube.face[c]; val h = picture.size; val w = picture[0].length
    val right = PICTURE_RIGHT[f]; val up = PICTURE_UP[f]
    // Cell centres are odd steps from -n+1 to n-1; column and row 0 are the left and the top of the face.
    val col = (along(right) + cube.dims[right / 2] - 1) / 2 - (cube.dims[right / 2] - w) / 2
    val row = (cube.dims[up / 2] - 1 - along(up)) / 2 - (cube.dims[up / 2] - h) / 2
    row in 0 until h && col in 0 until w && picture[row][col] == '#'
}
