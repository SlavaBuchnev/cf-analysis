package cf

import scala.jdk.CollectionConverters.*

import zio.logging.backend.SLF4J
import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}
import zio.{Scope, ZIO}

import ch.qos.logback.classic.spi.{ILoggingEvent, LoggingEvent}
import ch.qos.logback.classic.{Level, Logger, LoggerContext}
import ch.qos.logback.core.read.ListAppender
import net.logstash.logback.encoder.LogstashEncoder
import org.slf4j.LoggerFactory
import org.slf4j.event.KeyValuePair

/** Проверка моста ZIO → slf4j/logback: аннотации `ZIO.logAnnotate` должны оказываться в logback-событии
  * структурированными полями (SLF4J key-value pairs), которые JSON-энкодер пишет в отдельные поля лога.
  */
object StructuredLoggingSpec extends ZIOSpecDefault {

  // Форсируем привязку slf4j к logback до запуска тестов: иначе при параллельном выполнении getLogger
  // может вернуть SubstituteLogger и каст к logback Logger упадёт с ClassCastException
  LoggerFactory.getILoggerFactory

  def spec: Spec[TestEnvironment & Scope, Any] = suite("StructuredLoggingSpec")(
    test("аннотации ZIO попадают в logback-событие как key-value пары") {
      val logger = LoggerFactory.getLogger("cf").asInstanceOf[Logger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()

      ZIO
        .acquireRelease(ZIO.succeed { logger.addAppender(appender); appender })(a =>
          ZIO.succeed { logger.detachAppender(a); () },
        )
        .flatMap { _ =>
          (ZIO.logAnnotate("contestId", "42") {
            ZIO.logInfo("hello structured")
          } *>
            ZIO.succeed {
              val events = appender.list.asScala.filter(_.getMessage == "hello structured")
              assertTrue(
                events.size == 1,
                events.head.getLevel.toString == "INFO",
                events.head.getKeyValuePairs != null &&
                  events.head.getKeyValuePairs.contains(KeyValuePair("contestId", "42")),
              )
            }).provideSomeLayer[TestEnvironment](SLF4J.slf4j)
        }
    },
    test("LogstashEncoder сериализует key-value пары в JSON-поля") {
      ZIO.succeed {
        val context = new LoggerContext()
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter())
        val encoder = new LogstashEncoder()
        encoder.setContext(context)
        encoder.start()
        val event = new LoggingEvent(
          "cf.StructuredLoggingSpec",
          context.getLogger("cf"),
          Level.INFO,
          "hello {}",
          null,
          Array[AnyRef]("world"),
        )
        event.addKeyValuePair(new KeyValuePair("contestId", "42"))
        val json = new String(encoder.encode(event))
        assertTrue(
          json.contains("\"message\":\"hello world\""),
          json.contains("\"contestId\":\"42\""),
        )
      }
    },
  )
}
