plugins {
  kotlin("jvm")
  kotlin("plugin.spring")
  id("org.springframework.boot")
  id("io.spring.dependency-management")
}

java {
  sourceCompatibility = JavaVersion.VERSION_21
}

kotlin {
  jvmToolchain(21)
}

val springAiBomVersion = rootProject.findProperty("springAiVersion") as String

dependencyManagement {
  imports {
    mavenBom("org.springframework.ai:spring-ai-bom:$springAiBomVersion")
  }
}

dependencies {
  implementation("org.springframework.boot:spring-boot-starter-web")
  implementation("org.springframework.boot:spring-boot-starter-actuator")
  implementation("org.springframework.boot:spring-boot-starter-validation")
  implementation("org.springframework.boot:spring-boot-starter-jdbc")
  implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
  implementation("org.jetbrains.kotlin:kotlin-reflect")

  implementation("org.springframework.ai:spring-ai-starter-model-ollama")
  implementation("org.springframework.ai:spring-ai-starter-vector-store-pgvector")

  runtimeOnly("org.postgresql:postgresql")
  runtimeOnly("io.micrometer:micrometer-registry-prometheus")
}

tasks.getByName<Jar>("jar") {
  enabled = false
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
  archiveFileName.set("faq-assistant.jar")
}
