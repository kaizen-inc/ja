package ghsetup.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.option
import ghsetup.areas.Areas
import ghsetup.engine.Importer
import java.nio.file.Path

class ImportCommand : CliktCommand("import") {
    override fun help(context: Context) = "Read an org's live settings and propose a standard (for maintainers)."
    private val org by argument(help = "Org to read")
    private val repo by option("--repo", help = "Only this repo")

    override fun run() {
        val out = Path.of("out", "import", org)
        val s = Importer(GhFactory.client(), Areas.all()).run(org, repo, out) { echo(it, err = true) }
        echo("Read ${s.repos} repos (${s.skipped.size} skipped).")
        s.files.forEach { echo("Wrote $it") }
    }
}
