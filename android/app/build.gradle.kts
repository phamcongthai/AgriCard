plugins { id("com.android.application") }
val apiBaseUrl = providers.gradleProperty("agriApiBaseUrl").orElse("https://api.example.invalid")

// Demo CA is public material generated locally; it is trusted ONLY by debug APKs.
val debugSecurityResources = layout.buildDirectory.dir("generated/security-res/debug")
val generateDebugSecurityResources = tasks.register("generateDebugSecurityResources") {
 val directory = debugSecurityResources.get().asFile
 outputs.dir(debugSecurityResources)
 val ca = rootProject.file("../data/security/ca.crt")
 inputs.files(provider { if (ca.exists()) listOf(ca) else emptyList<java.io.File>() })
 doLast {
  directory.resolve("xml").mkdirs()
  val trust = if (ca.exists()) {
   directory.resolve("raw").mkdirs()
   ca.copyTo(directory.resolve("raw/local_demo_ca.crt"), overwrite=true)
   "<certificates src=\"@raw/local_demo_ca\" />"
  } else ""
  directory.resolve("xml/network_security_config.xml").writeText("""
   <network-security-config>
    <base-config cleartextTrafficPermitted="true"><trust-anchors><certificates src="system" /></trust-anchors></base-config>
    <debug-overrides><trust-anchors><certificates src="user" />$trust</trust-anchors></debug-overrides>
   </network-security-config>
  """.trimIndent())
 }
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(generateDebugSecurityResources) }
android {
 namespace="vn.agricard.mobile"
 compileSdk=37
 sourceSets["main"].kotlin.srcDir("../shared/src/main/java")
 sourceSets["main"].res.srcDir("../shared/src/main/res")
 sourceSets.getByName("debug").res.srcDir(debugSecurityResources.get().asFile)
 defaultConfig {
  applicationId="vn.agricard.mobile"
  minSdk=26
  targetSdk=37
  versionCode=3
  versionName="1.2.0-security"
  testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
  buildConfigField("String", "API_BASE_URL", "\"${apiBaseUrl.get().replace("\"", "")}\"")
 }
 buildFeatures { buildConfig=true }
 buildTypes {
  getByName("release") {
   isMinifyEnabled = true
   isShrinkResources = true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
  }
 }
 compileOptions {sourceCompatibility=JavaVersion.VERSION_11;targetCompatibility=JavaVersion.VERSION_11}
}
dependencies {
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
 androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
