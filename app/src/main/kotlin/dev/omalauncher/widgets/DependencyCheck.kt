package dev.omalauncher.widgets

import dev.omalauncher.linux.shellQuote

internal object DependencyCheck {
    class Missing(
        val packages: Set<String>,
        val programs: Set<String>,
    )

    /** pacman -T prints the packages that aren't installed. Names come from widget files: quoted. */
    fun script(
        packages: Collection<String>,
        programs: Collection<String>,
    ): String =
        (if (packages.isEmpty()) "" else {
            "command -v pacman >/dev/null || exit 1; deps=\$(pacman -T ${packages.joinToString(" ") { shellQuote(it) }}); status=\$?; " +
                "if [ \"\$status\" -ne 0 ] && { [ \"\$status\" -ne 127 ] || [ -z \"\$deps\" ]; }; then exit 1; fi; " +
                "if [ -n \"\$deps\" ]; then printf '%s\\n' \"\$deps\" | sed 's/^/pkg /' || exit 1; fi; "
        }) +
            (if (programs.isEmpty()) "" else "for c in ${programs.joinToString(" ") { shellQuote(it) }}; do command -v \"\$c\" >/dev/null || echo \"bin \$c\"; done; ") +
            "true"

    fun parse(out: String): Missing {
        val lines = out.lines().map { it.trim() }
        return Missing(
            lines.filter { it.startsWith("pkg ") }.map { it.removePrefix("pkg ") }.toSet(),
            lines.filter { it.startsWith("bin ") }.map { it.removePrefix("bin ") }.toSet(),
        )
    }
}
