import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// منطق صِرف بلا أندرويد: المواقيت والتخطيط والنصوص. يُختبر على أي جهاز.
plugins { kotlin("jvm") }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
dependencies { testImplementation(kotlin("test")) }
tasks.test { useJUnitPlatform() }
