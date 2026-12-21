package com.dunodoge.flowpage.core.model

/**
 * A link whose canonical form has already been produced by the single normalization entry point
 * (`LinkNormalizer.normalize`, design 3.2 / B-05). This type is a boundary marker: the model records
 * only that the value is a well-formed absolute HTTP(S) URL without surrounding whitespace, ensuring
 * no raw, unnormalized link can flow into [Bookmark].
 *
 * The full normalization rules (tracking-parameter stripping, query ordering, host casing, fragment
 * removal) are fixed by fixtures in the contracts layer; they are intentionally NOT reimplemented
 * here so there is exactly one normalization entry point.
 */
@JvmInline
value class NormalizedUrl private constructor(val value: String) {

    companion object {
        private const val SCHEME_SEPARATOR = "://"

        /** Validates an already-normalized value; rejects anything that is not absolute HTTP(S). */
        fun requireValid(value: String): NormalizedUrl {
            require(value == value.trim()) { "NormalizedUrl must not contain surrounding whitespace" }
            require(value.isNotEmpty()) { "NormalizedUrl must not be empty" }

            val separatorIndex = value.indexOf(SCHEME_SEPARATOR)
            require(separatorIndex > 0) { "NormalizedUrl must be an absolute URL with a scheme: $value" }

            val scheme = value.substring(0, separatorIndex).lowercase()
            require(scheme == "http" || scheme == "https") {
                "NormalizedUrl scheme must be http or https: $scheme"
            }

            val host = value.substring(separatorIndex + SCHEME_SEPARATOR.length)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
            require(host.isNotEmpty()) { "NormalizedUrl must have a non-empty host: $value" }
            require(!host.any { it.isWhitespace() }) { "NormalizedUrl host must not contain whitespace: $value" }

            return NormalizedUrl(value)
        }
    }
}