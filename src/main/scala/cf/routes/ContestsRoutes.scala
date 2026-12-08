package cf.routes

import zio.http.*
import zio.json.*
import zio.{Cause, ZIO}

import cf.codeforces.CodeforcesCache
import cf.errors.ContestNotFoundError
import cf.models.{ContestState, ContestSummary}

/** Роуты для работы с данными контестов Codeforces.
  *
  * Оба эндпоинта читают [[cf.models.ContestState]] из кэша: `GET /api/contests/{id}` отдаёт полный отсортированный дамп
  * посылок, `GET /api/contests/{id}/summary` — готовую агрегированную сводку ([[cf.models.ContestSummary]] считается в
  * памяти на лету, без обращений к Codeforces). Ошибки — в едином формате `{"error": ...}`: контест не найден → `404`,
  * сбой кэша → `500` с записью причины в лог (`ZIO.logErrorCause`). CORS-middleware применяется на уровне `HttpRoutes`.
  */
object ContestsRoutes {
  private case class ErrorResponse(error: String) derives JsonEncoder

  val routes: Routes[CodeforcesCache, Response] =
    Routes(
      Method.GET / "api" / "contests" / int("id") ->
        handler { (id: Int, _: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state => ZIO.succeed(Response.json(state.sorted.toJson)),
          )
        },
      Method.GET / "api" / "contests" / int("id") / "summary" ->
        handler { (id: Int, _: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state => ZIO.succeed(Response.json(ContestSummary.from(id, state).toJson)),
          )
        },
    )

  private def contestState(id: Int): ZIO[CodeforcesCache, Throwable, ContestState] =
    ZIO.serviceWithZIO[CodeforcesCache](_.get(id))

  /** Единый маппинг ошибок кэша в HTTP-ответ: «контест не найден» → `404`, прочие сбои → `500` с логом причины. */
  private def errorResponse(id: Int)(error: Throwable): ZIO[Any, Nothing, Response] =
    error match {
      case _: ContestNotFoundError =>
        ZIO.succeed(jsonError(Status.NotFound, s"Contest $id not found"))
      case other =>
        ZIO.logErrorCause(s"Failed to load contest $id", Cause.fail(other)) *>
          ZIO.succeed(jsonError(Status.InternalServerError, s"Failed to load contest $id"))
    }

  private def jsonError(status: Status, message: String): Response =
    Response.json(ErrorResponse(message).toJson).copy(status = status)
}
