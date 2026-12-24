import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, writeToString}
import kubescala.batch.v1.api.BatchV1Api
import kubescala.batch.v1.models.{
  Job,
  JobList,
  JobSpec,
  PodFailurePolicy,
  PodTemplateSpec
}
import kubescala.batch.v1.JsonSupport.given
import kubescala.events.api.EventsApi
import sttp.client4.testing.SyncBackendStub
import sttp.model.StatusCode

/**
  * Checks what the generated clients send and read, without a cluster.
  */
class KubernetesClientSpec extends munit.FunSuite {

  private val server = "https://kubernetes.example"
  private val batch  = BatchV1Api.withBearerTokenAuth(server, "test-token")

  test("sends the bearer token") {
    val events = EventsApi.withBearerTokenAuth(server, "test-token")

    assertEquals(
      batch.readBatchV1NamespacedJob("report", "team-a").header("Authorization"),
      Some("Bearer test-token")
    )
    assertEquals(events.getEventsAPIGroup.header("Authorization"), Some("Bearer test-token"))
  }

  test("refuses to compile a call from a client without a token") {
    assert(compileErrors("""BatchV1Api("http://x").listBatchV1NamespacedJob("a")""").nonEmpty)
    assertEquals(
      compileErrors(
        """BatchV1Api("http://x").withBearerTokenAuth("t").listBatchV1NamespacedJob("a")"""
      ),
      ""
    )
  }

  test("encodes path and query parameters") {
    val request =
      batch.listBatchV1NamespacedJob("team/a", labelSelector = Some("app=web"), limit = Some(5))

    assertEquals(
      request.uri.pathSegments.segments.map(_.v).toList,
      List("apis", "batch", "v1", "namespaces", "team/a", "jobs")
    )
    assert(request.uri.toString.contains("/namespaces/team%2Fa/jobs?"), request.uri.toString)
    assertEquals(request.uri.params.toMap, Map("labelSelector" -> "app=web", "limit" -> "5"))
  }

  test("reads a list of jobs") {
    val body    = """{"kind":"JobList","items":[{"metadata":{"name":"report"},"unknown":1}]}"""
    val backend = SyncBackendStub.whenAnyRequest.thenRespondAdjust(body)

    val names = batch
      .listBatchV1NamespacedJob("team-a")
      .send(backend)
      .body
      .map(_.items.flatMap(_.metadata).flatMap(_.name))

    assertEquals(names.toOption, Some(Seq("report")))
  }

  test("returns a refused request as an error") {
    val backend =
      SyncBackendStub.whenAnyRequest.thenRespondAdjust("Unauthorized", StatusCode.Unauthorized)

    val response = batch.listBatchV1NamespacedJob("team-a").send(backend)

    assertEquals(response.code, StatusCode.Unauthorized)
    assert(response.body.isLeft)
  }

  test("reads an enum value newer than the spec as the unknown case") {
    val job = readFromString[Job](
      """{"spec":{"template":{},"podFailurePolicy":{"rules":[{"action":"AddedLater"}]}}}"""
    )
    val actions = job.spec.flatMap(_.podFailurePolicy).toList.flatMap(_.rules).map(_.action.toString)

    assertEquals(actions, List("unknown_default_open_api"))
  }

  test("sends a required list even when it is empty") {
    val spec =
      JobSpec(template = PodTemplateSpec(), podFailurePolicy = Some(PodFailurePolicy(rules = Nil)))
    val job = writeToString(Job(spec = Some(spec)))

    assert(job.contains(""""podFailurePolicy":{"rules":[]}"""), job)
    assertEquals(writeToString(JobList(items = Nil)), """{"items":[]}""")
  }

}
