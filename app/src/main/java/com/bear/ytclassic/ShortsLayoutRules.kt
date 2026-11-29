package com.bear.ytclassic

/**
 * LayoutInflater.inflate() does not special-case a root &lt;include&gt; tag:
 * it calls createViewFromTag(..., "include"), which throws InflateException
 * ("Error inflating class include"). The "&lt;include /&gt; cannot be the root
 * element" check only lives in rInflate() (child tags). Same for &lt;merge&gt;
 * unless a parent is attached. Used by tests to keep Shorts layouts safe.
 */
object ShortsLayoutRules {
    private val xmlDecl = Regex("""<\?xml[\s\S]*?\?>""")
    private val firstTag = Regex("""<([A-Za-z_][\w.]*)""")

    fun rootTag(xml: String): String? =
        firstTag.find(xmlDecl.replace(xml, "").trim())?.groupValues?.get(1)

    fun canInflateAsLayoutRoot(tag: String?): Boolean =
        !tag.isNullOrEmpty() && tag != "include" && tag != "merge"
}
