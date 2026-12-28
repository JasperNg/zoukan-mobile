plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}

android {
    namespace = "tachiyomi.anime.data"

    sqldelight {
        databases {
            create("AnimeDatabase") {
                packageName.set("tachiyomi.anime.data")
                dialect(libs.sqldelight.sqliteDialect338)
                schemaOutputDirectory.set(project.file("./src/main/sqldelight"))
            }
        }
    }
}

kotlin {
    compilerOptions {
        optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
    }
}

dependencies {
    implementation(projects.sourceApi)
    implementation(projects.animeDomain)
    implementation(projects.core.common)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.jsonOkio)
    implementation(libs.kotlinx.serialization.protobuf)

    api(libs.bundles.sqldelight)
    implementation(libs.androidx.sqlite.bundled)

    testImplementation(libs.bundles.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("app.cash.sqldelight:sqlite-driver:${libs.versions.sqldelight.asProvider().get()}")
    testRuntimeOnly(libs.junit.platform.launcher)
}
