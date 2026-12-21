package dev.omalauncher.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StringFormatTest {
    private val specifier = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z]|%%""")

    @Test
    fun everyPercentSignInAFormattedStringStartsAFormatSpecifier() {
        val problems = mutableListOf<String>()
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        File("src/main/res").listFiles { f -> f.name.startsWith("values") }.orEmpty().forEach { dir ->
            dir.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().forEach { file ->
                val nodes = builder.parse(file).documentElement.getElementsByTagName("*")
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i) as Element
                    if (node.tagName != "string" && node.tagName != "item") continue
                    if (node.getAttribute("formatted") == "false") continue
                    var at = node.textContent.indexOf('%')
                    while (at >= 0) {
                        val match = specifier.matchAt(node.textContent, at)
                        if (match == null) {
                            problems += "${dir.name}/${file.name} ${node.getAttribute("name").ifEmpty { node.parentNode.let { (it as Element).getAttribute("name") } }}"
                            break
                        }
                        at = node.textContent.indexOf('%', at + match.value.length)
                    }
                }
            }
        }
        assertTrue("Format strings java.util.Formatter would refuse (a bare %1 needs to be %1\$s): $problems", problems.isEmpty())
    }
}
