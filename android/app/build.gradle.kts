plugins { id("com.android.application") }

android { namespace="vn.agricard.mobile";compileSdk=37
 sourceSets["main"].kotlin.srcDir("../shared/src/main/java")
 sourceSets["main"].res.srcDir("../shared/src/main/res")
 defaultConfig {applicationId="vn.agricard.mobile";minSdk=26;targetSdk=37;versionCode=2;versionName="1.1.0"
 testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
 }
 compileOptions {sourceCompatibility=JavaVersion.VERSION_11;targetCompatibility=JavaVersion.VERSION_11}
}
dependencies {
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
 androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
