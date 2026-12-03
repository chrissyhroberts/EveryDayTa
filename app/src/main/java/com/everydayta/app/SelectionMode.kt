package com.everydayta.app

/** How many tracked items may be recorded for one occurrence. */
enum class SelectionMode {
    ONE, MULTIPLE;

    companion object { const val MAX_ITEMS_PER_OCCURRENCE = 4 }
}
