package ru.bookvoice.app

import android.widget.TextView

// Kotlin synthetic property bridge for TextView's Java setter.
var TextView.textIsSelectable: Boolean
    get() = false
    set(value) { setTextIsSelectable(value) }
