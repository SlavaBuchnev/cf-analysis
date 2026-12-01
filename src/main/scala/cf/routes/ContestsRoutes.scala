package cf.routes

import zio.ZIO
import zio.http.*
import zio.json.*

import cf.codeforces.CodeforcesCache

/** Роуты для работы с данными контестов Codeforces.
  *
  * Эндпоинт `GET /api/contests/{id}` возвращает отсортированный список посылок контеста из кэша в формате JSON. При
  * ошибке доступа к кэшу возвращает `500`. CORS-middleware применяется на уровне `HttpRoutes`.
  */
object ContestsRoutes {

  val routes: Routes[CodeforcesCache, Response] =
    Routes(
      Method.GET / "api" / "contests" / int("id") ->
        handler { (id: Int, _: Request) =>
          ZIO
            .serviceWithZIO[CodeforcesCache](_.get(id))
            .foldZIO(
              e =>
                ZIO.logError(s"Failed to load contest $id: ${e.getMessage}") *>
                  ZIO.succeed(Response.status(Status.InternalServerError)),
              state => ZIO.succeed(Response.json(state.sorted.toJson)),
            )
        },
    )
}
