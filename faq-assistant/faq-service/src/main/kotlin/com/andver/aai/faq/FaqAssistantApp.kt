package com.andver.aai.faq

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class FaqAssistantApp

fun main(args: Array<String>) {
  runApplication<FaqAssistantApp>(*args)
}
