package cf.routes

import java.util.UUID

import zio.http.{Handler, Middleware, Request, Response, Routes, handler}
import zio.{Clock, UIO, ZIO, ZLayer}

import cf.codeforces.CodeforcesCache
import cf.configs.CorsConfig

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry

/** Все HTTP-роуты приложения, собранные в один `Routes[Any, Response]`.
  *
  * Объединяет [[ContestsRoutes]], [[MetricsRoutes]], [[HealthRoutes]] и [[StaticRoutes]], при включённой конфигурации
  * оборачивает всё дерево в CORS-middleware (`Middleware.cors`) и access-лог с `requestId`, и внедряет необходимое
  * окружение (`CodeforcesCache`, `PrometheusMeterRegistry` и `CorsConfig`).
  */
final case class HttpRoutes(routes: Routes[Any, Response])

object HttpRoutes {

  /** Access-лог: на каждый запрос — `requestId` (из заголовка `X-Request-Id` или сгенерированный) аннотацией ZIO,
    * которая пробрасывается во все логи цепочки обработки запроса, и запись `метод путь -> статус длительность`.
    */
  private val accessLog: Middleware[Any] = new Middleware[Any] {
    override def apply[Env1 <: Any, Err](routes: Routes[Env1, Err]): Routes[Env1, Err] =
      routes.transform[Env1] { h =>
        Handler.scoped[Env1](
          handler { (request: Request) =>
            val requestId = request.headers.get("X-Request-Id").getOrElse(UUID.randomUUID().toString)
            ZIO.logAnnotate("requestId", requestId) {
              for {
                start <- Clock.nanoTime
                response <- h(request)
                _ <- logAccess(request, response, start)
              } yield response
            }
          },
        )
      }
  }

  /** Запись access-лога из именованного метода, чтобы логгер был `cf.routes.HttpRoutes`, а не анонимный класс
    * middleware.
    */
  private def logAccess(request: Request, response: Response, startedAtNanos: Long): UIO[Unit] =
    Clock.nanoTime.flatMap { end =>
      ZIO.logInfo(
        s"${request.method} ${request.path} -> ${response.status.code} ${(end - startedAtNanos) / 1000000}ms",
      )
    }

  private def buildRoutes(cors: CorsConfig): Routes[CodeforcesCache & PrometheusMeterRegistry, Response] = {
    val all = ContestsRoutes.routes ++ MetricsRoutes.routes ++ HealthRoutes.routes ++ StaticRoutes.routes
    val withCors = if (cors.enabled) all @@ Middleware.cors(cors.toMiddlewareConfig) else all
    withCors @@ accessLog
  }

  val layer: ZLayer[CodeforcesCache & PrometheusMeterRegistry & CorsConfig, Nothing, HttpRoutes] =
    ZLayer.fromZIO {
      ZIO.environment[CodeforcesCache & PrometheusMeterRegistry & CorsConfig].map { env =>
        HttpRoutes(buildRoutes(env.get[CorsConfig]).provideEnvironment(env))
      }
    }
}
