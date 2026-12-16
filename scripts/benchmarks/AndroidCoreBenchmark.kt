package com.aetherexa.photoflow.core

import kotlin.random.Random
import kotlin.system.measureNanoTime

fun main() {
    val random = Random(2026)
    val inputs = mutableListOf<DuplicateSignature>()
    val categories = Category.entries.filter { it !in setOf(Category.REVIEW, Category.SCREENSHOTS, Category.PAYMENTS) }
    repeat(900) { i ->
        inputs.add(if (i % 5 == 0 && i > 0) {
            val previous = inputs[random.nextInt(i)]
            previous.copy(hash = previous.hash xor (1L shl random.nextInt(64)) xor (1L shl random.nextInt(64)))
        } else DuplicateSignature(categories.random(random), random.nextLong(), random.nextDouble(0.6, 2.1)))
    }
    fun original(): IntArray = IntArray(inputs.size) { i ->
        val candidate = inputs[i]
        var match = -1
        for (j in 0 until i) {
            val old = inputs[j]
            if (old.category == candidate.category &&
                CategoryEngine.looksLikeDuplicate(old.hash, candidate.hash, old.aspectRatio, candidate.aspectRatio)) {
                match = j
                break
            }
        }
        match
    }
    fun indexed(): IntArray {
        val index = DuplicateIndex()
        return IntArray(inputs.size) { index.add(it, inputs[it]) ?: -1 }
    }
    val expected = original()
    check(indexed().contentEquals(expected))
    repeat(25) { original(); indexed() }
    val oldTimes = LongArray(51)
    val newTimes = LongArray(51)
    repeat(51) { i ->
        oldTimes[i] = measureNanoTime { check(original().contentEquals(expected)) }
        newTimes[i] = measureNanoTime { check(indexed().contentEquals(expected)) }
    }
    val old = oldTimes.sorted()[25] / 1e6
    val improved = newTimes.sorted()[25] / 1e6
    println("900 synthetic signatures, all matches identical; median baseline %.3f ms, indexed %.3f ms (%+.1f%%).".format(old, improved, 100 * (improved / old - 1)))
    val cadence = ScanCadence(900)
    println("Fast import UI publication count: " + (1..900).count { cadence.shouldPublish(it, it.toLong()) } + " of 900")
}
