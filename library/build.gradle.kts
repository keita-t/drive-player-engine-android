plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

/** What build.sh leaves: the native libraries, and the engine's sources with their test media. */
val work = rootProject.layout.projectDirectory.dir(".local_build")

android {
    namespace = "com.keitat.driveplayer.engine"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        // As the native libraries are built for (build.sh).
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        // For `build.sh coverage`. The AAR is the release build.
        debug { enableUnitTestCoverage = true }
    }
    sourceSets {
        getByName("main").jniLibs.directories += work.dir("jni/android").asFile.path
        getByName("androidTest").assets.directories += work.dir("engine/fixtures").asFile.path
    }
    packaging {
        // Stripped as far as they are to be by build.sh's builds.
        jniLibs.keepDebugSymbols += "**/*.so"
    }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

// These tests run the native library on this machine. Everything of it but the audio output is the same there.
tasks.withType<Test>().configureEach {
    val host = work.dir("jni/host").asFile.path
    inputs.dir(host)
    systemProperty("java.library.path", host)
    systemProperty("fixtures", work.dir("engine/fixtures").asFile.path)
    environment("LD_LIBRARY_PATH", host)
    // Where a native library that counts what is reached (`build.sh coverage`) writes that.
    providers.environmentVariable("LLVM_PROFILE_FILE").orNull?.let { environment("LLVM_PROFILE_FILE", it) }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.keitat.driveplayer"
            artifactId = "engine-android"
            version = "0.1.0"
            afterEvaluate { from(components["release"]) }
            pom {
                name = "drive-player-engine for Android"
                description = "A gapless audio playback engine for Android: Kotlin API, JNI and AudioTrack output"
                url = "https://github.com/keita-t/drive-player-engine-android"
                licenses {
                    license {
                        name = "GNU Lesser General Public License, version 2.1 or later"
                        url = "https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html"
                    }
                }
            }
        }
    }
    repositories {
        maven {
            name = "local"
            url = uri(work.dir("repository"))
        }
    }
}
