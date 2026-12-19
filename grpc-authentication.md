# Authentication in gRPC

How a gRPC server knows who is calling, and how a client proves it: TLS and mutual TLS on the
connection, tokens on each call, and an interceptor that checks them. Everything below was run
with grpc-java 1.86.0 (Netty transport, the JDK's TLS provider, Java 25).

Labels: **(lab)** seen in the runs below; **(code)** read in the grpc-java 1.86.0 sources
(`grpc-api`, `grpc-core`, `grpc-netty`, `grpc-auth`); **(docs)** from the gRPC documentation.

## Contents

- [0. Short answers](#0-short-answers)
- [1. Two layers: the connection and the call](#1-two-layers-the-connection-and-the-call)
- [2. The lab](#2-the-lab)
- [3. TLS: the client checks the server (lab)](#3-tls-the-client-checks-the-server-lab)
- [4. Mutual TLS: the server checks the client (lab)](#4-mutual-tls-the-server-checks-the-client-lab)
- [5. Tokens on each call: `CallCredentials` (lab + code)](#5-tokens-on-each-call-callcredentials-lab--code)
- [6. Checking the token on the server: an interceptor (lab)](#6-checking-the-token-on-the-server-an-interceptor-lab)
- [7. A token on a plaintext channel (lab + code)](#7-a-token-on-a-plaintext-channel-lab--code)
- [8. The per-call authority check (lab + code)](#8-the-per-call-authority-check-lab--code)
- [9. In Kubernetes and in the cloud (docs)](#9-in-kubernetes-and-in-the-cloud-docs)
- [10. Checklist](#10-checklist)
- [Related notes](#related-notes)
- [Sources](#sources)

---

## 0. Short answers

- **gRPC has no login of its own.** It is HTTP/2, so authentication is TLS on the connection plus
  headers on each call. A bearer token is just the `authorization` header, sent as gRPC metadata.
- **Two kinds of credentials, two layers.** `ChannelCredentials` secure the connection (TLS, mTLS);
  `CallCredentials` add metadata to each call (a bearer token). `CompositeChannelCredentials`
  combines them.
- **mTLS identifies a workload; a token identifies a workload or a user.** With mTLS the identity
  is the client certificate, checked once per connection. With a token it's the token's claims,
  checked on every call.
- **The server checks in a `ServerInterceptor`,** before the handler runs. It answers
  `UNAUTHENTICATED` (16) when it can't tell who is calling and `PERMISSION_DENIED` (7) when it can,
  but the caller isn't allowed. The lab captured the `UNAUTHENTICATED` one on the wire as a
  trailers-only response; `PERMISSION_DENIED` is closed by the same code.
- **grpc-java doesn't stop you sending a token over plaintext.** It tells your `CallCredentials`
  the channel's security level (`NONE` or `PRIVACY_AND_INTEGRITY`), and the credentials decide. The
  lab's token went over h2c as readable bytes. Google's adapter (`grpc-auth`) refuses; a
  hand-written one must check.
- **`CallCredentials` run on every call.** Three calls ran `applyRequestMetadata` three times, so
  caching and refreshing the token is the credentials' job.

## 1. Two layers: the connection and the call

| | Connection: `ChannelCredentials` / `ServerCredentials` | Call: `CallCredentials` |
|---|---|---|
| What | TLS, optionally with a client certificate (mTLS) | metadata added to each call's HEADERS, usually `authorization: Bearer …` |
| When it's checked | once, in the TLS handshake | on every call, by the server's code |
| Identity | the certificate's subject or SAN (e.g. a SPIFFE URI) | the token's `sub`, `azp`/`client_id`, scopes |
| Who checks | the TLS library, before any gRPC frame | an interceptor you write, or a proxy (Envoy, a mesh) |
| Failure seen by the client | `UNAVAILABLE`, cause `SSLHandshakeException` | `UNAUTHENTICATED` or `PERMISSION_DENIED` from the server |
| grpc-java classes | `TlsChannelCredentials`, `TlsServerCredentials`, `InsecureChannelCredentials` | `CallCredentials`, `MoreCallCredentials.from(GoogleCredentials)` in `grpc-auth` |

Most production setups use both: TLS (often mTLS from a service mesh) for the connection, and a
token for the user or the calling app.

## 2. The lab

One Java program, `AuthLab`, starts three servers and runs one client case per command-line
argument. The methods use a `byte[]` marshaller, as in [grpc-java-http2.md](grpc-java-http2.md).

| Port | Server credentials | Interceptor | Methods |
|---|---|---|---|
| 50061 | TLS, certificate for `orders.lab` | `BearerInterceptor` (JWT) | `lab.Orders/Get` (scope `orders.read`), `lab.Orders/Cancel` (scope `orders.write`) |
| 50062 | mTLS: `clientAuth(REQUIRE)`, trusts `lab-ca` | `PeerCertInterceptor` | the same |
| 50063 | plaintext | `BearerInterceptor` | the same |
| 50064 | a Python TCP relay to 50063 that writes every byte to a file | | |

Certificates, made with openssl for the lab:

| File | Subject | SAN | Issuer | Extended key usage |
|---|---|---|---|---|
| `server.crt` | `CN=orders.lab` | `DNS:orders.lab` only | `lab-ca` | serverAuth |
| `web.crt` | `CN=orders-web` | `URI:spiffe://lab.local/ns/orders/sa/orders-web` | `lab-ca` | clientAuth |
| `rogue.crt` | `CN=orders-web` | the same URI | `rogue-ca` | clientAuth |

Tokens are RS256 JWTs signed with a key pair the program generates at startup (the "issuer").
Claims: `iss` `https://issuer.lab`, `sub` `orders-web`, `aud` `orders.lab`, `scope`
`orders.read`, and `exp` five minutes ahead. The decoded payload of the one used below:

```json
{"alg":"RS256","typ":"JWT","kid":"lab-1"}
{"iss":"https://issuer.lab","sub":"orders-web","aud":"orders.lab","scope":"orders.read","iat":1796436771,"exp":1796437071}
```

The servers:

```java
ServerCredentials tls = TlsServerCredentials.create(serverCrt, serverKey);
ServerCredentials mtls = TlsServerCredentials.newBuilder()
    .keyManager(serverCrt, serverKey)
    .trustManager(caCrt)                                        // which CA may sign client certificates
    .clientAuth(TlsServerCredentials.ClientAuth.REQUIRE)        // NONE, OPTIONAL or REQUIRE
    .build();
Grpc.newServerBuilderForPort(50061, tls)
    .addService(ServerInterceptors.intercept(service(), new BearerInterceptor())).build().start();
Grpc.newServerBuilderForPort(50062, mtls)
    .addService(ServerInterceptors.intercept(service(), new PeerCertInterceptor())).build().start();
Grpc.newServerBuilderForPort(50063, InsecureServerCredentials.create())
    .addService(ServerInterceptors.intercept(service(), new BearerInterceptor())).build().start();
```

The handler only answers with who the interceptor said was calling:

```java
out.onNext(("ok: " + new String(req) + " for " + PRINCIPAL.get()).getBytes());
```

## 3. TLS: the client checks the server (lab)

`TlsChannelCredentials` with the lab CA as the trust anchor:

```java
ChannelCredentials creds = TlsChannelCredentials.newBuilder().trustManager(caCrt).build();
ManagedChannel ch = Grpc.newChannelBuilderForAddress("localhost", 50061, creds)
    .overrideAuthority("orders.lab")
    .build();
```

Three runs:

| Case | Channel | Result |
|---|---|---|
| T1 | dialled `localhost`, no `overrideAuthority` | `UNAVAILABLE "io exception"`, cause `SSLHandshakeException: (certificate_unknown) No subject alternative DNS name matching localhost found.` |
| T2 | `TlsChannelCredentials.create()`: the JDK's default trust store | `UNAVAILABLE`, cause `PKIX path building failed: … unable to find valid certification path to requested target` |
| T3 | lab CA + `overrideAuthority("orders.lab")`, no token | handshake OK; the server's interceptor answered `UNAUTHENTICATED "missing bearer token"` |

- **The name checked is the channel's authority.** By default that's the host you dialled; the
  certificate has to name it in its SAN. `overrideAuthority` changes both the name checked and
  the `:authority` header. It's for tests and for addresses that aren't the service's name. In
  production, dial the name the certificate carries.
- **A handshake failure is `UNAVAILABLE`, not `UNAUTHENTICATED`.** The client never reached gRPC;
  the reason is only in the exception's cause chain, so log causes.
- **No TLS settings means the system trust store**, as with HTTPS.

## 4. Mutual TLS: the server checks the client (lab)

The client adds its certificate and key:

```java
ChannelCredentials creds = TlsChannelCredentials.newBuilder()
    .keyManager(webCrt, webKey)
    .trustManager(caCrt)
    .build();
```

The server reads the verified certificate from the call's transport attributes. The TLS library
has already checked the chain, so this is only about *who*:

```java
SSLSession ssl = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
X509Certificate peer = (X509Certificate) ssl.getPeerCertificates()[0];
String uri = peer.getSubjectAlternativeNames().stream()
    .filter(san -> (Integer) san.get(0) == 6)             // 6 = uniformResourceIdentifier
    .map(san -> (String) san.get(1)).findFirst().orElse("-");
Context ctx = Context.current().withValue(PRINCIPAL, "cert " + uri);
return Contexts.interceptCall(ctx, call, headers, next);
```

| Case | Client certificate | Result |
|---|---|---|
| M1 | `web.crt` (lab-ca) | OK: `ok: order-42 for cert spiffe://lab.local/ns/orders/sa/orders-web` |
| M2 | none | `UNAVAILABLE "ssl exception"`, cause `SSLHandshakeException: (certificate_required) Received fatal alert: certificate_required` |
| M3 | `rogue.crt` (rogue-ca) | the same `certificate_required` alert |

M1's server log:

```text
server: peer subject=CN=orders-web uri-san=spiffe://lab.local/ns/orders/sa/orders-web issuer=CN=lab-ca TLSv1.3 TLS_AES_128_GCM_SHA256
```

**Why M3 failed with "certificate required" and not "unknown CA".** The JDK's TLS debug log
(`-Djavax.net.debug=ssl:handshake`) shows the server's CertificateRequest naming the CAs it
accepts:

```text
"CertificateRequest": {
  "extensions": [
    "certificate_authorities (47)": {
      "certificate authorities": [
        CN=lab-ca]
    },
```

The client's key manager only offers a certificate issued by one of those, found none, and sent
an empty chain:

```text
X509Authentication.java:225|No X.509 cert selected for [EC, EdDSA, RSA, RSASSA-PSS]
...
Empty client certificate chain
Fatal (CERTIFICATE_REQUIRED): Received fatal alert: certificate_required
```

So the rogue certificate never left the client. Either way the server rejected the connection
during the handshake, before any HTTP/2 frame.

- **The SPIFFE URI is the useful identity.** It names the namespace and service account, which
  is what service meshes put in workload certificates (§9). The CN is free text.
- **mTLS identity is per connection.** Every call on the connection has the same peer
  certificate; there's no per-call user. Put users in a token.

## 5. Tokens on each call: `CallCredentials` (lab + code)

`CallCredentials` has one method. grpc-java calls it when a call is about to create its stream,
and the call waits until the credentials either apply metadata or fail:

```java
static class BearerToken extends CallCredentials {
    final String token; final boolean requireTls;

    @Override public void applyRequestMetadata(RequestInfo info, Executor appExecutor, MetadataApplier applier) {
        if (requireTls && info.getSecurityLevel() != SecurityLevel.PRIVACY_AND_INTEGRITY) {
            applier.fail(Status.UNAUTHENTICATED.withDescription("refusing to send a bearer token without TLS"));
            return;
        }
        Metadata m = new Metadata();
        m.put(AUTHORIZATION, "Bearer " + token);          // Metadata.Key.of("authorization", ASCII_STRING_MARSHALLER)
        applier.apply(m);
    }
}
```

Attached per call, or to every call of the channel:

```java
stub.withCallCredentials(new BearerToken(token, true));                     // per stub or per call
ChannelCredentials both = CompositeChannelCredentials.create(tlsCreds, new BearerToken(token, true));
ManagedChannel ch = Grpc.newChannelBuilderForAddress("orders.lab", 443, both).build();
```

What `RequestInfo` held in the lab **(lab)**:

```text
creds: method=lab.Orders/Get authority=orders.lab securityLevel=PRIVACY_AND_INTEGRITY
```

Where the values come from, `CallCredentialsApplyingTransportFactory.newStream` **(code)**:

```java
CallCredentials creds = callOptions.getCredentials();
if (creds == null) {
  creds = channelCallCredentials;
} else if (channelCallCredentials != null) {
  creds = new CompositeCallCredentials(channelCallCredentials, creds);    // channel's, then the call's
}
...
public SecurityLevel getSecurityLevel() {
  return firstNonNull(
      delegate.getAttributes().get(GrpcAttributes.ATTR_SECURITY_LEVEL),
      SecurityLevel.NONE);
}
...
} catch (Throwable t) {
  applier.fail(Status.UNAUTHENTICATED
      .withDescription("Credentials should use fail() instead of throwing exceptions")
      .withCause(t));
}
```

The Netty transport sets the level when the connection is negotiated **(code)**: TLS sets
`PRIVACY_AND_INTEGRITY` (and `TRANSPORT_ATTR_SSL_SESSION`), plaintext sets `NONE`.

**They run on every call.** Three calls on a channel with `CompositeChannelCredentials` **(lab)**:

```text
### C1 channel-level credentials
  creds: method=lab.Orders/Get authority=orders.lab securityLevel=PRIVACY_AND_INTEGRITY
  client: OK "ok: order-42 for token sub=orders-web"
### C2 ...
### C3 ...
  applyRequestMetadata called 3 times for 3 calls
```

So the credentials must cache the token and refresh it before it expires; fetching a new token
inside `applyRequestMetadata` on every call would add a round trip to the identity provider per
call. Do slow work on `appExecutor` and call `applier.apply` later: the call waits for it.
Google's adapter leaves caching to the `Credentials` object **(code)**: "Credentials is expected
to manage caching internally if the metadata is fetched over the network."

The token on the wire, from Netty's frame logger (`io.grpc.netty.NettyClientHandler` and
`NettyServerHandler` at `FINE`) on the TLS channel. It logs frames after decryption, so the
header is visible here and nowhere on the network **(lab)**:

```text
OUTBOUND HEADERS: streamId=3 headers=GrpcHttp2OutboundHeaders[:authority: orders.lab, :path: /lab.Orders/Get,
  :method: POST, :scheme: https, content-type: application/grpc, te: trailers, user-agent: grpc-java-netty/1.86.0,
  grpc-accept-encoding: gzip, authorization: Bearer eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6ImxhYi0xIn0.eyJpc3Mi…,
  grpc-timeout: 4801489u] padding=0 endStream=false
INBOUND HEADERS: streamId=3 headers=GrpcHttp2RequestHeaders[:path: /lab.Orders/Get, :authority: orders.lab,
  :method: POST, :scheme: https, te: trailers, content-type: application/grpc, user-agent: grpc-java-netty/1.86.0,
  grpc-accept-encoding: gzip, authorization: Bearer eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6ImxhYi0xIn0.eyJpc3Mi…,
  grpc-timeout: 4801489u] padding=0 endStream=false
```

The credentials' metadata goes after the reserved headers and before `grpc-timeout`. (Lines
wrapped; the token is cut here, and shown in full in §7.)

## 6. Checking the token on the server: an interceptor (lab)

```java
static class BearerInterceptor implements ServerInterceptor {
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                       ServerCallHandler<Q, R> next) {
        String method = call.getMethodDescriptor().getFullMethodName();
        String h = headers.get(AUTHORIZATION);
        if (h == null || !h.startsWith("Bearer ")) return reject(call, Status.UNAUTHENTICATED, "missing bearer token");
        // verify the RS256 signature with the issuer's public key → "bad signature"
        // then iss → "wrong issuer", aud → "wrong audience", exp → "token expired"
        List<String> scopes = Arrays.asList(claim(claims, "scope").split(" "));
        if (!scopes.contains(REQUIRED_SCOPE.get(method)))
            return reject(call, Status.PERMISSION_DENIED, "needs scope " + REQUIRED_SCOPE.get(method));
        Context ctx = Context.current().withValue(PRINCIPAL, "token sub=" + claim(claims, "sub"));
        return Contexts.interceptCall(ctx, call, headers, next);         // the handler runs with ctx
    }
}

static <Q, R> ServerCall.Listener<Q> reject(ServerCall<Q, R> call, Status status, String why) {
    Metadata trailers = new Metadata();
    trailers.put(AUTH_ERROR, why);                                       // x-auth-error, the lab's own
    call.close(status.withDescription(why), trailers);
    return new ServerCall.Listener<>() { };                              // ignore the request
}
```

Runs against the TLS server **(lab)**:

| Case | Token | Method | Result |
|---|---|---|---|
| T3 | none | Get | `UNAUTHENTICATED "missing bearer token"` |
| T4 | valid, `orders.read` | Get | OK: `ok: order-42 for token sub=orders-web` |
| T5 | valid, `orders.read` | Cancel (needs `orders.write`) | `PERMISSION_DENIED "needs scope orders.write"` |
| T6 | expired a minute ago | Get | `UNAUTHENTICATED "token expired"` |
| T7 | signed by another key | Get | `UNAUTHENTICATED "bad signature"` |
| T8 | `aud` `billing.lab` | Get | `UNAUTHENTICATED "wrong audience"` |

Each rejection reached the client with the trailers
`Metadata(content-type=application/grpc,x-auth-error=…)`. On the wire it is a trailers-only
response: one HEADERS frame with END_STREAM, no DATA. The plaintext copy of T3 through the relay
**(lab)**:

```text
c2s: HEADERS stream=3 len=141 flags=0x4
   :authority: localhost:50064
   :path: /lab.Orders/Get
   ...
c2s: DATA stream=3 len=13 flags=0x1
   data: b'\x00\x00\x00\x00\x08order-42'
s2c: HEADERS stream=3 len=105 flags=0x5
   :status: 200
   content-type: application/grpc
   x-auth-error: missing bearer token
   grpc-status: 16
   grpc-message: missing bearer token
```

- **`:status` is 200.** HTTP-level status isn't where gRPC errors go; `grpc-status: 16` is
  `UNAUTHENTICATED`. A proxy that turns gRPC into REST (grpc-gateway, Envoy's transcoder) maps 16
  to HTTP 401 and 7 to 403 **(docs)**.
- **The request was already sent.** The client sends HEADERS and DATA without waiting, so a
  rejected call still uploads its request. For a large upload, check identity before streaming.
- **Context carries the identity to the handler.** `Contexts.interceptCall` makes `PRINCIPAL.get()`
  work on the handler's thread; the handler never reads headers.
- **The interceptor is per service** here (`ServerInterceptors.intercept(service, …)`). Health
  checks and reflection are separate services, so they can stay open while `lab.Orders` is
  protected.
- **Check signature, issuer, audience and expiry before scopes.** The lab's issuer key is in
  memory; a real server fetches the issuer's JWKS (by `kid`) and caches it, as in
  [oauth-grants-and-client-auth.md](oauth-grants-and-client-auth.md).

## 7. A token on a plaintext channel (lab + code)

Through the relay to the plaintext server, with two credentials **(lab)**:

```text
### P1 plaintext + token, credentials don't check
  creds: method=lab.Orders/Get authority=localhost:50064 securityLevel=NONE
  client: OK "ok: order-42 for token sub=orders-web"
### P2 plaintext + token, credentials require TLS
  creds: method=lab.Orders/Get authority=localhost:50064 securityLevel=NONE
  client: UNAUTHENTICATED "refusing to send a bearer token without TLS" trailers=Metadata()
```

What the relay captured for P1, HPACK-decoded with Python's `hpack` library, as anyone on the
path could:

```text
c2s: HEADERS stream=3 len=714 flags=0x4
   raw HPACK: 410f6c6f63616c686f73743a3530303634440f2f6c61622e4f72646572732f47657483865f106170706c…
   :authority: localhost:50064
   :path: /lab.Orders/Get
   :method: POST
   :scheme: http
   content-type: application/grpc
   te: trailers
   user-agent: grpc-java-netty/1.86.0
   grpc-accept-encoding: gzip
   authorization: Bearer eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6ImxhYi0xIn0.eyJpc3MiOiJodHRwczovL2lzc3Vlci5sYWIiLCJzdWIiOiJvcmRlcnMtd2ViIiwiYXVkIjoib3JkZXJzLmxhYiIsInNjb3BlIjoib3JkZXJzLnJlYWQiLCJpYXQiOjE3OTY0MzY3NzEsImV4cCI6MTc5NjQzNzA3MX0.XtPUPmYsOBN6RdQhaXvC-WM3SEBN1klFalDhiyf_ZTcl3a7ExpEzFXz0zNNBKEDkCQOJEZHaGM0ej_MBpDsskxfhGwjaPy__qbxRqExeQP_cSrZr7WBu5mMkqI_wZse7dG_DwK9qaRhPqwMb6DcfLzcYL--2xNyQ1vp-YscHN7DhvlW-idPnT0bLkvZYOuNG4ZZdOBuCr9zz4oD4u0hjNRsst3z0K8DiSuvmL0GuHMOoTFkv3q5_rxq_DEj6jYYprDFZkURARGRVCS9VhwQ_mAGee6qq20yRL9eNmYvVyX2P4Y3tEqSN6ymkv0H4QAuc_WnyiI9vEzN8zDNRZo8FJg
   grpc-timeout: 4891800u
```

The decoder isn't even needed. grpc-java sent the value as an HPACK literal without Huffman
coding (`57 7f ba 03` = literal with indexing, name `authorization` from the static table, value
length 569), so the raw bytes contain the text:

```text
b'pt-encoding\x04gzipW\x7f\xba\x03Bearer eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXV'
```

P2 sent nothing: the capture has no stream 5. The credentials failed before the stream was
created.

**Who enforces this.** grpc-core only reports the level (§5). Google's `grpc-auth` adapter refuses
for every `GoogleCredentials` **(code)**:

```java
// All GoogleCredentials instances are bearer tokens and should only be used on private
// channels. This catches all return values from GoogleCredentials.getApplicationDefault().
requirePrivacy = GOOGLE_CREDENTIALS_CLASS.isInstance(creds);
...
if (requirePrivacy && !allowedSecurityLevel(info, SecurityLevel.PRIVACY_AND_INTEGRITY)) {
  applier.fail(Status.UNAUTHENTICATED
      .withDescription("Credentials require channel with PRIVACY_AND_INTEGRITY security level. "
          + "Observed security level: " + security));
```

grpc-go makes the same choice part of its interface: `PerRPCCredentials.RequireTransportSecurity()`
**(docs)**. In grpc-java, a hand-written `CallCredentials` has to check `getSecurityLevel()` itself,
as `BearerToken` does.

The one place plaintext is normal is behind a sidecar that does TLS for the app (§9): the app's
own channel is h2c to `localhost`, and the mesh encrypts between Pods. There the app's credentials
see `NONE` and must be allowed to send anyway, which is a deliberate exception, not a default.

## 8. The per-call authority check (lab + code)

A call can set its own authority, e.g. to reach a virtual host behind one proxy:
`CallOptions.DEFAULT.withAuthority("billing.lab")`. The connection's certificate is for
`orders.lab`. By default **(lab)**:

```text
### T9 per-call authority billing.lab
  creds: method=lab.Orders/Get authority=billing.lab securityLevel=PRIVACY_AND_INTEGRITY
WARNING: Peer hostname verification during rpc failed for authority 'billing.lab'. This will be an error in the future.
  client: OK "ok: order-42 for token sub=orders-web"
```

The call went through, with a warning. With the environment variable
`GRPC_ENABLE_PER_RPC_AUTHORITY_CHECK=true` the same call failed before anything was sent:

```text
  client: UNAVAILABLE "Peer hostname verification during rpc failed for authority 'billing.lab'" trailers=Metadata()
    cause: java.security.cert.CertificateException: No subject alternative DNS name matching billing.lab found.
```

From `NettyClientHandler.createStream` **(code)**:

```java
static boolean enablePerRpcAuthorityCheck =
    GrpcUtil.getFlag("GRPC_ENABLE_PER_RPC_AUTHORITY_CHECK", false);
...
if (!authorityVerificationStatus.isOk() && !enablePerRpcAuthorityCheck) {
  logger.log(Level.WARNING, ... " This will be an error in the future." ...);
}
```

Two things to notice: the result is cached per authority on the connection, and the call
credentials had already run with `authority=billing.lab`. A token minted for the authority (as
`grpc-auth`'s self-signed JWTs are, with audience `https://<authority>/<service>`) would have
been minted for a name the server never proved it owns. Turn the flag on.

## 9. In Kubernetes and in the cloud (docs)

| Setting | Connection | Call | Note |
|---|---|---|---|
| API server → etcd | mTLS with client certificates (`--etcd-certfile`, `--etcd-keyfile`, `--etcd-cafile`) | none | [grpc-in-kubernetes.md](grpc-in-kubernetes.md) §2 ran it without TLS |
| kubelet → CRI, CSI | a Unix socket | none | the socket file's permissions are the access control; the lab saw `:authority: localhost` |
| Service mesh (Istio, Linkerd) | the sidecar does mTLS with SPIFFE identities (`spiffe://<trust-domain>/ns/<ns>/sa/<sa>`) | the app's own token, if any | the app talks h2c to its sidecar; mesh policy authorizes by the peer's SPIFFE ID |
| Proxyless gRPC with xDS | `XdsChannelCredentials` / `XdsServerCredentials`: certificates and policy pushed by the control plane | | the mesh's mTLS without a sidecar |
| Google Cloud APIs | TLS | `MoreCallCredentials.from(GoogleCredentials.getApplicationDefault())`, an OAuth token | `grpc-auth`; refuses plaintext (§7) |
| Google infrastructure | ALTS (`AltsChannelCredentials`): mutual authentication by service account, no certificates | | only between Google Cloud workloads |
| Azure | TLS | a token from `DefaultAzureCredential`, in a `CallCredentials` adapter | [azure-default-credential.md](azure-default-credential.md) |
| An edge proxy (Envoy) | TLS terminated at Envoy, often re-encrypted | Envoy's `jwt_authn` filter or `ext_authz` checks the token before the call reaches the app | the app may still re-check |
| A Pod calling another Pod as itself | TLS | a projected service account token (`audience` set to the callee), checked with `TokenReview` or the cluster's JWKS | [workload-identity.md](workload-identity.md) has the token files |

## 10. Checklist

1. **TLS on every channel that carries a token**, and check the server's name (no
   `overrideAuthority` in production unless the address isn't a name).
2. **mTLS for service-to-service identity**, by SPIFFE URI or SAN, not CN. Usually the mesh does
   this.
3. **A token for users and apps**, sent by `CallCredentials` that cache, refresh, and refuse
   `SecurityLevel.NONE` unless a sidecar does TLS.
4. **One server interceptor** that verifies signature, issuer, audience and expiry, returns
   `UNAUTHENTICATED`, then checks the method's permission and returns `PERMISSION_DENIED`. Put the
   identity in `Context`.
5. **Keep health and reflection unauthenticated, but nothing else**: intercept per service.
6. **Log the cause chain of `UNAVAILABLE`**: TLS failures are only there.
7. **Set `GRPC_ENABLE_PER_RPC_AUTHORITY_CHECK=true`** if any call overrides its authority.

## Related notes

- [grpc-java-http2.md](grpc-java-http2.md): how grpc-java builds HEADERS and trailers-only
  responses; §13 is TLS and ALPN.
- [grpc-in-kubernetes.md](grpc-in-kubernetes.md): gRPC inside Kubernetes (etcd, CRI, CSI) and
  its transports.
- [grpc-load-balancing.md](grpc-load-balancing.md): connections and Pods; every new connection
  repeats the TLS handshake.
- [oauth-grants-and-client-auth.md](oauth-grants-and-client-auth.md): where the bearer tokens
  come from.
- [workload-identity.md](workload-identity.md): Kubernetes service account tokens as credentials.

## Sources

- grpc-java 1.86.0 sources: `io.grpc.CallCredentials`, `TlsChannelCredentials`,
  `TlsServerCredentials`, `internal/CallCredentialsApplyingTransportFactory`,
  `netty/ProtocolNegotiators`, `netty/NettyClientHandler`,
  `auth/GoogleAuthLibraryCallCredentials` (Maven Central `io.grpc:*:1.86.0:sources`)
- gRPC, Authentication: https://grpc.io/docs/guides/auth/
- gRPC, Status codes: https://grpc.github.io/grpc/core/md_doc_statuscodes.html
- grpc-go, `credentials.PerRPCCredentials`: https://pkg.go.dev/google.golang.org/grpc/credentials#PerRPCCredentials
- SPIFFE ID: https://spiffe.io/docs/latest/spiffe-about/spiffe-concepts/#spiffe-id
