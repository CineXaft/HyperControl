plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cinexaft.hypercontrol"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cinexaft.hypercontrol"
        minSdk = 35
        ndk { abiFilters += "arm64-v8a" }
        // Note: SDK 37 not yet available; using 35 for now
        targetSdk = 37
        versionCode = 6
        versionName = "1.0.5"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        // No full Kotlin reflection is used; omit its built-ins and build-time metadata.
        resources {
            excludes += "kotlin/*.kotlin_builtins"
            excludes += "kotlin/**/*.kotlin_builtins"
            excludes += "kotlin-tooling-metadata.json"
        }
        // Keep DEX deflated; Android requires resources.arsc to remain Stored.
        dex { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

}

dependencies {
    // Injected into the Settings process: AndroidX and framework classes come from
    // com.android.settings at runtime, exactly like the original 73 KB APK.
    compileOnly("androidx.appcompat:appcompat:1.7.0")
    compileOnly("androidx.fragment:fragment:1.8.5")
    compileOnly("androidx.preference:preference:1.2.1")
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly(project(":device-stubs"))
}

tasks.register("writePartitionInputs") {
    dependsOn("compileReleaseJavaWithJavac", "compileReleaseKotlin", "processReleaseResources", "extractProguardFiles")
    doLast {
        val javacTask = tasks.named("compileReleaseJavaWithJavac", org.gradle.api.tasks.compile.JavaCompile::class.java).get()
        val javacDir = javacTask.destinationDirectory.get().asFile
        val kotlinDir = layout.buildDirectory.dir("tmp/kotlin-classes/release").get().asFile
        val rJar = layout.buildDirectory.file(
            "intermediates/compile_and_runtime_not_namespaced_r_class_jar/release/processReleaseResources/R.jar"
        ).get().asFile
        val aaptRules = layout.buildDirectory.file(
            "intermediates/aapt_proguard_file/release/processReleaseResources/aapt_rules.txt"
        ).get().asFile
        val defaultProguard = android.getDefaultProguardFile("proguard-android-optimize.txt")
        val projectProguard = file("proguard-rules.pro")
        val runtimeJars = configurations.getByName("releaseRuntimeClasspath").files
            .filter { it.isFile && it.name.endsWith(".jar") }
        val runtimePaths = runtimeJars.map { it.canonicalPath }.toSet()
        val runtimeNames = runtimeJars.map { it.name }.toSet()
        val excludeLib = setOf(javacDir.canonicalPath, kotlinDir.canonicalPath, rJar.canonicalPath) + runtimePaths
        val libraryJars = linkedSetOf<java.io.File>()
        android.bootClasspath.filter { it.isFile }.forEach { libraryJars.add(it) }
        javacTask.classpath.files
            .filter { f ->
                f.exists() && f.canonicalPath !in excludeLib &&
                    runtimeNames.none { rn -> f.name == rn || f.name == "jetified-$rn" }
            }
            .forEach { libraryJars.add(it) }

        val out = layout.buildDirectory.file("intermediates/partition-inputs.txt").get().asFile
        out.parentFile.mkdirs()
        val lines = mutableListOf<String>()
        lines.add("PROGRAM_DIR=${javacDir.canonicalPath}")
        lines.add("PROGRAM_DIR=${kotlinDir.canonicalPath}")
        lines.add("PROGRAM_JAR=${rJar.canonicalPath}")
        runtimeJars.forEach { lines.add("PROGRAM_JAR=${it.canonicalPath}") }
        libraryJars.forEach { lines.add("LIBRARY_JAR=${it.canonicalPath}") }
        listOf(defaultProguard, aaptRules, projectProguard)
            .filter { it.isFile }
            .forEach { lines.add("PROGUARD=${it.canonicalPath}") }
        out.writeText(lines.joinToString("\n") + "\n")
    }
}
