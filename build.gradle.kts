// hoshi-card is built as a module of the host app's Gradle build (`include(":hoshi-card")`).
// It declares no plugin versions: the Android Gradle plugin and Kotlin come from the host's build
// classpath (root `plugins { ... apply false }` or buildSrc), so hosts on different toolchains
// build it with their own.
//
// AGP 9 compiles Kotlin itself (built-in Kotlin). Older AGP, or AGP 9 with
// `android.builtInKotlin=false`, needs the Kotlin Android plugin, which is applied here then.

import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

apply(plugin = "com.android.library")

val agpMajor = extensions.getByType<LibraryAndroidComponentsExtension>().pluginVersion.major
val builtInKotlin = agpMajor >= 9 &&
    providers.gradleProperty("android.builtInKotlin").orNull?.trim()?.toBoolean() != false
if (!builtInKotlin) apply(plugin = "org.jetbrains.kotlin.android")

extensions.configure<LibraryExtension> {
    namespace = "hoshi.card"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

// Opt-in JRP parity run against a private golden corpus (JrpParityTest skips without these).
val jrpParityDir = providers.environmentVariable("HOSHI_JRP_PARITY_DIR")
val jrpSudachiDic = providers.environmentVariable("HOSHI_SUDACHI_DIC")
tasks.withType<Test>().configureEach {
    if (jrpParityDir.isPresent && jrpSudachiDic.isPresent) {
        systemProperty("HOSHI_JRP_PARITY_DIR", jrpParityDir.get())
        systemProperty("HOSHI_SUDACHI_DIC", jrpSudachiDic.get())
        maxHeapSize = "3g"
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}

// Versions live here so every host resolves the same ones (Gradle picks the newest on conflict).
dependencies {
    "implementation"("com.worksap.nlp:sudachi:0.7.5")
    "implementation"("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    // StateFlow and Flow are part of the public API.
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

    "testImplementation"("junit:junit:4.13.2")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
