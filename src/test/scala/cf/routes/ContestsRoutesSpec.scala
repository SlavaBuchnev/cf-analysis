package cf.routes

import zio.http.{Response, Routes, Status}
import zio.test.{Spec, TestEnvironment, assertTrue}
import zio.{Scope, ULayer, ZIO}

import cf.codeforces.CodeforcesCache
import cf.errors.ContestNotFoundError
import cf.models.ContestState
import cf.models.Fixtures.submission
import cf.utils.RoutesSpec

object ContestsRoutesSpec extends RoutesSpec[CodeforcesCache] {

  def envLayer: ULayer[CodeforcesCache] = mock[CodeforcesCache]

  def routesUnderTest: Routes[CodeforcesCache, Response] = ContestsRoutes.routes

  def spec: Spec[TestEnvironment & Scope, Any] =
    suite("ContestsRoutesSpec")(
      getContestTests,
      getSummaryTests,
      getUserCardTests,
      getSubmissionsTests,
      unknownRouteTests,
    )

  private def getContestTests = suite("GET /api/contests/:id")(
    testWithRoutes("returns 200 with sorted submissions") { (cache, routes) =>
      cache.get
        .expects(1)
        .returnsZIO(ContestState.from(List(submission(id = 2L), submission(id = 1L))))
      for {
        response <- runRoute(routes, get("/api/contests/1"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"id\":1"),
        body.contains("\"id\":2"),
      )
    },
    testWithRoutes("returns empty array for contest with no submissions") { (cache, routes) =>
      cache.get.expects(1).returnsZIO(ContestState.from(Nil))
      for {
        response <- runRoute(routes, get("/api/contests/1"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body == "[]",
      )
    },
    testWithRoutes("returns 404 with error body when contest not found") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(ContestNotFoundError(1)))
      for {
        response <- runRoute(routes, get("/api/contests/1"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.NotFound,
        body.contains("\"error\""),
        body.contains("Contest 1 not found"),
      )
    },
    testWithRoutes("returns 500 with error body when cache lookup fails") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(new RuntimeException("boom")))
      for {
        response <- runRoute(routes, get("/api/contests/1"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.InternalServerError,
        body.contains("\"error\""),
      )
    },
  )

  private def getSummaryTests = suite("GET /api/contests/:id/summary")(
    testWithRoutes("returns 200 with aggregated summary from cache") { (cache, routes) =>
      cache.get
        .expects(1)
        .returnsZIO(
          ContestState.from(
            List(
              submission(id = 1L, verdict = "OK", programmingLanguage = "C++"),
              submission(id = 2L, verdict = "WRONG_ANSWER", programmingLanguage = "C++"),
            ),
          ),
        )
      for {
        response <- runRoute(routes, get("/api/contests/1/summary"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"contestId\":1"),
        body.contains("\"totalSubmissions\":2"),
        body.contains("\"accepted\":1"),
        body.contains("\"byVerdict\""),
        body.contains("\"languages\""),
        body.contains("\"problems\""),
      )
    },
    testWithRoutes("returns 404 with error body when contest not found") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(ContestNotFoundError(1)))
      for {
        response <- runRoute(routes, get("/api/contests/1/summary"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.NotFound,
        body.contains("\"error\""),
        body.contains("Contest 1 not found"),
      )
    },
    testWithRoutes("returns 500 with error body when cache lookup fails") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(new RuntimeException("boom")))
      for {
        response <- runRoute(routes, get("/api/contests/1/summary"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.InternalServerError,
        body.contains("\"error\""),
      )
    },
  )

  private def getUserCardTests = suite("GET /api/contests/:id/users/:handle")(
    testWithRoutes("returns 200 with participant card") { (cache, routes) =>
      cache.get.expects(1).returnsZIO(ContestState.from(List(submission(id = 1L))))
      for {
        response <- runRoute(routes, get("/api/contests/1/users/user"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"handle\":\"user\""),
        body.contains("\"totalSubmissions\":1"),
      )
    },
    testWithRoutes("returns 404 when participant has no submissions") { (cache, routes) =>
      cache.get.expects(1).returnsZIO(ContestState.from(List(submission(id = 1L))))
      for {
        response <- runRoute(routes, get("/api/contests/1/users/ghost"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.NotFound,
        body.contains("\"error\""),
        body.contains("ghost"),
      )
    },
    testWithRoutes("returns 404 with error body when contest not found") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(ContestNotFoundError(1)))
      for {
        response <- runRoute(routes, get("/api/contests/1/users/user"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.NotFound,
        body.contains("\"error\""),
      )
    },
  )

  private def getSubmissionsTests = suite("GET /api/contests/:id/submissions")(
    testWithRoutes("returns 200 with total and items") { (cache, routes) =>
      cache.get.expects(1).returnsZIO(ContestState.from(List(submission(id = 2L), submission(id = 1L))))
      for {
        response <- runRoute(routes, get("/api/contests/1/submissions"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"total\":2"),
        body.contains("\"items\":["),
      )
    },
    testWithRoutes("applies filters and pagination from query params") { (cache, routes) =>
      cache.get
        .expects(1)
        .returnsZIO(
          ContestState.from(
            List(
              submission(id = 1L, verdict = "OK"),
              submission(id = 2L, verdict = "WRONG_ANSWER"),
              submission(id = 3L, verdict = "OK"),
            ),
          ),
        )
      for {
        response <- runRoute(routes, get("/api/contests/1/submissions?verdict=OK&from=1&count=1"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"total\":2"),
        body.contains("\"id\":3"),
        !body.contains("\"id\":1"),
      )
    },
    testWithRoutes("normalizes invalid params to defaults") { (cache, routes) =>
      cache.get.expects(1).returnsZIO(ContestState.from(List(submission(id = 1L), submission(id = 2L))))
      for {
        response <- runRoute(routes, get("/api/contests/1/submissions?count=0&from=-5&sort=sideways"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.Ok,
        body.contains("\"total\":2"),
        body.contains("\"id\":1"),
        body.contains("\"id\":2"),
      )
    },
    testWithRoutes("returns 404 with error body when contest not found") { (cache, routes) =>
      cache.get.expects(1).returns(ZIO.fail(ContestNotFoundError(1)))
      for {
        response <- runRoute(routes, get("/api/contests/1/submissions"))
        body <- bodyOf(response)
      } yield assertTrue(
        response.status == Status.NotFound,
        body.contains("\"error\""),
      )
    },
  )

  private def unknownRouteTests = suite("unknown routes")(
    testWithRoutes("returns 404 for unknown path") { (_, routes) =>
      for {
        response <- runRoute(routes, get("/api/unknown"))
      } yield assertTrue(response.status == Status.NotFound)
    },
  )
}
