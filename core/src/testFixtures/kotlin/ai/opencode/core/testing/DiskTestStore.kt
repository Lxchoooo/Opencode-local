package ai.opencode.core.testing

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.withDependencies
import ai.opencode.core.sharing.LiveSharedBytes
import ai.opencode.core.sharing.SharedStore
import android.content.Context

/** A fresh reference cache backed by the application's actual JSON writer. */
fun diskTestStore(context: Context): SharedStore =
    withDependencies({ this[AppContext] = context }) { SharedStore(LiveSharedBytes.create()) }
