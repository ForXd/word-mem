plugins { id("com.android.application") }

abstract class BundleWebApp : DefaultTask() {
    @get:InputFile abstract val ui: RegularFileProperty
    @get:InputFile abstract val notice: RegularFileProperty
    @get:Input abstract val releaseVersion: Property<String>
    @get:InputFile abstract val words: RegularFileProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun bundle() {
        val template = ui.get().asFile.readText()
        val marker = "/*wordfolio-native:lexicon*/ []"
        check(template.contains(marker)) { "Wordfolio vocabulary insertion point missing" }
        val output = assets.file("word-memory.html").get().asFile
        output.parentFile.mkdirs()
        // Embedded JSON must not terminate the surrounding HTML script.
        val lexicon = words.get().asFile.readText().replace("<", "\\u003c")
        val licenseText = groovy.json.JsonOutput.toJson(notice.get().asFile.readText()).replace("<", "\\u003c")
        val licenseMarker = "/*wordfolio-native:license*/ \"\""
        val versionMarker = "/*wordfolio-native:version*/ ''"
        check(template.contains(licenseMarker) && template.contains(versionMarker))
        output.writeText(template.replace(marker, lexicon).replace(licenseMarker, licenseText)
            .replace(versionMarker, groovy.json.JsonOutput.toJson(releaseVersion.get())))
    }
}
androidComponents.onVariants { variant ->
    val bundle = tasks.register<BundleWebApp>("bundleWordfolio" + variant.name.replaceFirstChar { it.uppercase() }) {
        ui.set(rootProject.layout.projectDirectory.file("docs/word-memory.html"))
        words.set(layout.projectDirectory.file("src/main/lexicon/words.json"))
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
        versionCode = 10100
        versionName = "1.1.0"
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
dependencies { implementation("androidx.core:core:1.13.1") }
