package ai.opencode.feature.session

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import android.widget.FrameLayout
import java.io.Closeable

/** The preview variant supplies the view. The session owns navigation and document selection. */
abstract class RustSessionPanel(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs), Closeable {
    companion object {
        fun layout(context: Context): Int? = Intent()
            .setClassName(context.packageName, "ai.opencode.app.local.RustPreviewActivity")
            .resolveActivityInfo(context.packageManager, android.content.pm.PackageManager.GET_META_DATA)
            ?.metaData?.getInt("ai.opencode.preview.PANEL")?.takeIf { it != 0 }
    }

    abstract fun open(ticket: String?, pick: (Intent) -> Unit, exit: () -> Unit)
    abstract fun documents(data: Intent?)
}
