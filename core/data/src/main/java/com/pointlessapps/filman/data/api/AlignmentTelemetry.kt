package com.pointlessapps.filman.data.api

/**
 * Reports subtitle search / alignment progress to a remote error tracker. `core:data` has no tracker
 * dependency, so the app installs a real implementation in [AlignmentTelemetry.instance].
 *
 * Never pass raw video URLs: use [redactUrl] first, they carry signed tokens.
 */
interface AlignmentTelemetry {
    fun breadcrumb(step: String, data: Map<String, String?> = emptyMap())

    /** One event per alignment attempt (success or not). [outcome] is one of [AlignmentOutcome]. */
    fun captureAttempt(outcome: String, data: Map<String, String?> = emptyMap())

    fun captureError(throwable: Throwable, data: Map<String, String?> = emptyMap())

    object NoOp : AlignmentTelemetry {
        override fun breadcrumb(step: String, data: Map<String, String?>) = Unit
        override fun captureAttempt(outcome: String, data: Map<String, String?>) = Unit
        override fun captureError(throwable: Throwable, data: Map<String, String?>) = Unit
    }

    companion object {
        @Volatile
        var instance: AlignmentTelemetry = NoOp
    }
}

object AlignmentOutcome {
    const val SUCCESS = "success"
    const val LOW_CONFIDENCE = "low_confidence"
    const val NO_REFERENCE = "no_reference"
    const val SEARCH_ERROR = "search_error"
    const val NO_SUBTITLE_CONTENT = "no_subtitle_content"
    const val ERROR = "error"
}

private val EXTENSION_REGEX = Regex("^[A-Za-z0-9]{1,5}$")

/**
 * Reduces [url] to `scheme://host/…ext`. Path, query (e.g. `wsSecret`, `wsTime`) and fragment are dropped.
 */
fun redactUrl(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val schemeEnd = url.indexOf("://")
    if (schemeEnd <= 0) return "invalid-url"
    val scheme = url.substring(0, schemeEnd)
    val rest = url.substring(schemeEnd + 3)
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        .substringAfterLast('@')
        .substringBefore(':')
    if (authority.isBlank()) return "invalid-url"
    val path = rest.substringBefore('?').substringBefore('#')
    val lastSegment = path.substringAfter('/', "").substringAfterLast('/')
    val ext = lastSegment.substringAfterLast('.', "").takeIf { EXTENSION_REGEX.matches(it) }
    return buildString {
        append(scheme).append("://").append(authority)
        if (path.contains('/')) append("/…")
        if (ext != null) append('.').append(ext.lowercase())
    }
}
