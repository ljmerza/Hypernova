package com.prudnikweb.hypernova.entry

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/** Each change of the values after the first one (the first value isn't a change). */
fun <T> Flow<T>.changesAfterFirst(): Flow<T> = distinctUntilChanged().drop(1)
