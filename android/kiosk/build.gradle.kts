import java.util.Properties

plugins { id("com.android.application") }

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun mqttProp(key: String, def: String = "") = localProps.getProperty(key, def).replace("\"", "\\\"")

android {
    namespace = "vn.agricard.kiosk"
    compileSdk = 37
    defaultConfig {
        applicationId = "vn.agricard.kiosk"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "MQTT_HOST", "\"${mqttProp("MQTT_HOST")}\"")
        buildConfigField("int", "MQTT_PORT", mqttProp("MQTT_PORT", "8883"))
        buildConfigField("String", "MQTT_USERNAME", "\"${mqttProp("MQTT_USERNAME")}\"")
        buildConfigField("String", "MQTT_PASSWORD", "\"${mqttProp("MQTT_PASSWORD")}\"")
        buildConfigField("String", "MQTT_SECRET", "\"${mqttProp("MQTT_SECRET")}\"")
    }
    buildFeatures { buildConfig = true }
    sourceSets["main"].kotlin.srcDir("../shared/src/main/java")
    sourceSets["main"].res.srcDir("../shared/src/main/res")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.mqttv3)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
