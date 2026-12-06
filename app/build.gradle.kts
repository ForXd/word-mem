import java.util.Base64
plugins { id("com.android.application") }

abstract class BundleWebApp : DefaultTask() {
    @get:InputFile abstract val ui: RegularFileProperty
    @get:InputFiles abstract val artwork: ConfigurableFileCollection
    @get:InputFile abstract val notice: RegularFileProperty
    @get:Input abstract val releaseVersion: Property<String>
    @get:InputFile abstract val words: RegularFileProperty
    @get:InputFile abstract val specialist: RegularFileProperty
    @get:InputFile abstract val languages: RegularFileProperty
    @get:InputFiles abstract val courseNotices: ConfigurableFileCollection
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun bundle() {
        val template = ui.get().asFile.readText()
        val marker = "/*wordfolio-native:lexicon*/ []"
        check(template.contains(marker)) { "Wordfolio vocabulary insertion point missing" }
        val output = assets.file("word-memory.html").get().asFile
        output.parentFile.mkdirs()
        // Embedded JSON must not terminate the surrounding HTML script.
        val lexicon = words.get().asFile.readText().replace("<", "\\u003c")
        val notices = listOf(notice.get().asFile) + courseNotices.files.sortedBy { it.name }
        val licenseText = groovy.json.JsonOutput.toJson(notices.joinToString("\n\n") { it.readText() }).replace("<", "\\u003c")
        val licenseMarker = "/*wordfolio-native:license*/ \"\""
        val versionMarker = "/*wordfolio-native:version*/ ''"
        check(template.contains(licenseMarker) && template.contains(versionMarker))
        var page = template.replace(marker, lexicon).replace(licenseMarker, licenseText)
            .replace(versionMarker, groovy.json.JsonOutput.toJson(releaseVersion.get()))
        for ((name, file) in listOf("specialist" to specialist, "languages" to languages)) {
            val courseMarker = "/*wordfolio-native:$name*/ []"
            check(page.contains(courseMarker)) { "Missing course insertion point: $name" }
            page = page.replace(courseMarker, file.get().asFile.readText().replace("<", "\\u003c"))
        }
        // Keep artwork offline inside the single HTML document allowed by the WebView.
        for (image in artwork.files) {
            val reference = "art/${image.name}"
            check(page.contains(reference)) { "Missing artwork reference: $reference" }
            val encoded = Base64.getEncoder().encodeToString(image.readBytes())
            page = page.replace(reference, "data:image/webp;base64,$encoded")
        }
        output.writeText(page)
    }
}
androidComponents.onVariants { variant ->
    val bundle = tasks.register<BundleWebApp>("bundleWordfolio" + variant.name.replaceFirstChar { it.uppercase() }) {
        ui.set(rootProject.layout.projectDirectory.file("docs/word-memory.html"))
        artwork.from(rootProject.fileTree("docs/art") { include("*.webp") })
        words.set(layout.projectDirectory.file("src/main/lexicon/words.json"))
        specialist.set(layout.projectDirectory.file("src/main/lexicon/specialist.json"))
        languages.set(layout.projectDirectory.file("src/main/lexicon/languages.json"))
        courseNotices.from("src/main/lexicon/specialist-NOTICE.txt", "src/main/lexicon/languages-NOTICE.txt")
        notice.set(layout.projectDirectory.file("src/main/lexicon/NOTICE.txt"))
        releaseVersion.set(variant.outputs.single().versionName)
    }
    variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleWebApp::assets)
}

android {
    namespace = "cn.wordfolio.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "cn.wordfolio.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 10500
        versionName = "1.5.0"
    }
    val storePath = providers.environmentVariable("WORDFOLIO_KEYSTORE").orNull
    if (storePath != null) {
        val signing = signingConfigs.create("wordfolioRelease") {
            storeFile = file(storePath)
            storePassword = providers.environmentVariable("WORDFOLIO_STORE_PASSWORD").get()
            keyAlias = "wordfolio"
            keyPassword = storePassword
        }
        buildTypes.getByName("release").signingConfig = signing
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
