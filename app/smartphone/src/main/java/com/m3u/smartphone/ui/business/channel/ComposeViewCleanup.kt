package com.m3u.smartphone.ui.business.channel

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewGroup
import androidx.collection.MutableObjectList
import androidx.compose.ui.platform.AbstractComposeView

/**
 * Recursively disposes and detaches all [AbstractComposeView] instances under [root].
 */
internal fun disposeAndDetachComposeViews(root: ViewGroup?) {
    root ?: return
    val composeViews = mutableListOf<AbstractComposeView>()
    collectComposeViews(root, composeViews)
    composeViews.forEach { composeView ->
        composeView.disposeComposition()
        (composeView.parent as? ViewGroup)?.removeView(composeView)
    }
}

private fun collectComposeViews(
    group: ViewGroup,
    out: MutableList<AbstractComposeView>,
) {
    for (index in 0 until group.childCount) {
        val child = group.getChildAt(index)
        if (child is AbstractComposeView) {
            out.add(child)
        } else if (child is ViewGroup) {
            collectComposeViews(child, out)
        }
    }
}

/**
 * Workaround for Compose UI 1.11.x retaining detached [AndroidComposeView] instances in its
 * static `AndroidComposeView.composeViews` [MutableObjectList] after unbalanced window
 * attach/detach sequences (such as PiP transitions on `PlayerActivity`).
 *
 * Only removes entries that are already detached from a window and whose [Context] chain
 * resolves to [activity]. Safe no-op if the internal field is absent or renamed.
 */
internal fun scrubDetachedComposeViewsForActivity(activity: Activity): Int = runCatching {
    val androidComposeViewClass = Class.forName(ANDROID_COMPOSE_VIEW_CLASS_NAME)
    val composeViewsField = androidComposeViewClass
        .getDeclaredField(COMPOSE_VIEWS_FIELD_NAME)
        .apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    val composeViews = composeViewsField.get(null) as? MutableObjectList<Any> ?: return@runCatching 0
    pruneDetachedViewsForOwner(composeViews) { entry ->
        entry is View && !entry.isAttachedToWindow && entry.context.isOwnedBy(activity)
    }
}.getOrDefault(0)

internal fun <T> pruneDetachedViewsForOwner(
    composeViews: MutableObjectList<T>,
    isDetachedForOwner: (T) -> Boolean,
): Int {
    var removed = 0
    synchronized(composeViews) {
        for (index in composeViews.size - 1 downTo 0) {
            val entry = composeViews[index]
            if (isDetachedForOwner(entry)) {
                composeViews.removeAt(index)
                removed += 1
            }
        }
    }
    return removed
}

internal fun Context?.isOwnedBy(activity: Activity): Boolean {
    var current = this
    var depth = 0
    while (current != null && depth < MAX_CONTEXT_WRAPPER_DEPTH) {
        if (current === activity) return true
        current = (current as? ContextWrapper)?.baseContext
        depth += 1
    }
    return false
}

private const val ANDROID_COMPOSE_VIEW_CLASS_NAME =
    "androidx.compose.ui.platform.AndroidComposeView"
private const val COMPOSE_VIEWS_FIELD_NAME = "composeViews"
private const val MAX_CONTEXT_WRAPPER_DEPTH = 16
