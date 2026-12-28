// Android merges libraries' strings by name, even when their Moko packages differ.
// Namespace the generated Android IDs while keeping the upstream XML and Kotlin accessors intact.
tasks.matching { it.name == "generateMRandroidMain" }.configureEach {
    val prefix = project.name.removePrefix("i18n-") + "_"
    inputs.property("androidResourcePrefix", prefix)
    doLast {
        outputs.files.asFileTree.matching {
            include("**/multiplatform_strings.xml", "**/multiplatform_plurals.xml", "**/*.kt")
        }.forEach { file ->
            val text = file.readText()
            val namespaced = if (file.extension == "kt") {
                text.replace("R.string.", "R.string.$prefix").replace("R.plurals.", "R.plurals.$prefix")
            } else {
                text.replace("<string name=\"", "<string name=\"$prefix")
                    .replace("<plurals name=\"", "<plurals name=\"$prefix")
            }
            file.writeText(namespaced)
        }
    }
}
