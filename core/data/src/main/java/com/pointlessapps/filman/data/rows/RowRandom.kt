package com.pointlessapps.filman.data.rows

import kotlin.random.Random

/**
 * One random seed per app process. Rows derived from it stay stable while the user moves
 * between tabs and change on the next app launch.
 */
object SessionSeed {
    val value: Long = Random.nextLong()
}

fun createRng(seed: Long, vararg salt: Any): Random =
    Random(seed xor salt.joinToString("|").hashCode().toLong())

fun Random.randomPage(maxPage: Int): Int = nextInt(1, maxOf(1, maxPage) + 1)

fun <T> Random.pickOne(list: List<T>): T? =
    if (list.isEmpty()) null else list[nextInt(list.size)]
