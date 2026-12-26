plugins {
  kotlin("jvm") apply false
  kotlin("plugin.spring") apply false
  id("org.springframework.boot") apply false
  id("io.spring.dependency-management") apply false
}

allprojects {
  group = "com.andver"
  version = "0.1.0-SNAPSHOT"

  repositories {
    mavenCentral()
  }
}

subprojects {
  pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
    dependencies {
      "testImplementation"("org.springframework.boot:spring-boot-starter-test")
      "testImplementation"("io.mockk:mockk:1.13.13")
    }

    tasks.withType<Test> {
      useJUnitPlatform()
      testLogging {
        events("passed", "skipped", "failed")
        showExceptions = true
        showCauses = true
        showStackTraces = true
      }
    }
  }
}
