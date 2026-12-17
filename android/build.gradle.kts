import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import org.gradle.internal.extensions.core.extra
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
	alias(libs.plugins.android.library)
	alias(libs.plugins.vanniktech.publish)
}

android {
	namespace = "ch.admin.geo.openswissmaps"

	compileSdk = libs.versions.android.compileSdk.get().toInt()

	defaultConfig {
		minSdk = libs.versions.android.minSdk.get().toInt()

		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
		consumerProguardFiles("consumer-rules.pro")
		externalNativeBuild {
			cmake {
				arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", "-DCMAKE_UNITY_BUILD=" + project.extra["io.openmobilemaps.unityBuild"])
				cppFlags += "-std=c++23 -frtti -fexceptions -O2"
			}
		}
	}

	buildTypes {
		getByName("debug") {
			buildConfigField("String", "VERSION_NAME", "\"${providers.gradleProperty("VERSION_NAME").getOrElse("unspecified")}\"")
		}
		getByName("release") {
			buildConfigField("String", "VERSION_NAME", "\"${providers.gradleProperty("VERSION_NAME").getOrElse("unspecified")}\"")
		}
	}

	externalNativeBuild {
		cmake {
			path = file("CMakeLists.txt")
		}
	}

	sourceSets {
		named("main") {
			kotlin.directories += "../bridging/android/java"
		}
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_21
		targetCompatibility = JavaVersion.VERSION_21
	}

	buildFeatures {
		prefab = true
		prefabPublishing = true
		buildConfig = true
	}

	prefab {
		create("openswissmaps") {
			headers = ".cpp_includes"
		}
	}

	packagingOptions {
		jniLibs.excludes += setOf(
			"**/libmapscore.so",
			"**/liblayergps.so",
			"**/libc++_shared.so"
		)
	}

	buildTypes {
		getByName("release") {
			ndk {
				debugSymbolLevel = "SYMBOL_TABLE"
			}
		}
	}

	// Latest LTS version (as of September 2026)
	ndkVersion = "30.0.16248370"
}

tasks.withType<KotlinCompile>().configureEach {
	compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
}

val headersDir = project.file(".cpp_includes")
headersDir.mkdirs()
// Collect public C++ headers into .cpp_includes at execution time. The old
// configuration-time delete + copy rewrote the dir on every Gradle configure
// (e.g. each IDE/LSP sync), which retriggered file watchers in a loop.
val copyHeaders by tasks.registering(Sync::class) {
	val headerSources = project.files(
		"src/main/cpp",
		"../bridging/android/jni",
		"../shared/public",
		"../shared/src"
	)
	duplicatesStrategy = DuplicatesStrategy.FAIL
	from(headerSources.asFileTree.files)
	include("**/*.h")
	into(headersDir)
}

tasks.named("preBuild") {
	dependsOn(copyHeaders)
}

// The published prefab package points at .cpp_includes, so make sure it exists.
tasks.matching { it.name.startsWith("prefab") }.configureEach {
	dependsOn(copyHeaders)
}

afterEvaluate {
	listOf("Debug", "Release").forEach { variant ->
		tasks.matching { it.name.startsWith("configureCMake${variant}[") }.configureEach {
			dependsOn(":mapscore:prefab${variant}Package")
			dependsOn(":layergps:prefab${variant}Package")
		}
	}
}

publishing {
	repositories {
		maven {
			val ubiqueMavenUrl: String by extra
			val ubiqueMavenUser: String by extra
			val ubiqueMavenPass: String by extra

			name = "UbiqueMaven"
			url = uri(ubiqueMavenUrl)
			credentials {
				username = ubiqueMavenUser
				password = ubiqueMavenPass
			}
			authentication {
				create<BasicAuthentication>("basic")
				create<DigestAuthentication>("digest")
			}
		}
	}
}

mavenPublishing {
	configure(AndroidSingleVariantLibrary(variant = "release"))

	publishToMavenCentral(true)
	signAllPublications()
}

dependencies {
	implementation(fileTree("libs") { include("*.jar") })
	implementation(libs.androidx.annotation)
	implementation(libs.androidx.lifecycle.runtime)
	implementation(libs.kotlinx.coroutines.android)

	api(projects.mapscore)
	api(projects.layergps)
	implementation(libs.ubique.djinni)

	testImplementation(libs.junit)
	androidTestImplementation(libs.androidx.junit)
	androidTestImplementation(libs.androidx.espresso.core)
}

tasks.named("clean") {
	doLast {
		project.delete("${projectDir}/build")
		project.delete("${projectDir}/.cxx")
	}
}
