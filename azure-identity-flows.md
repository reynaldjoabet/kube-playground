# Azure identity and access: users, apps, and who grants what (lab)

Who signs in, who gets a token, who grants a permission to whom, and what Azure checks when a call
arrives. Each flow is run with the Azure SDK for Java against floci-az, a local Azure emulator, and
shown request by request. Labels:

- **(lab)**: run here, output copied as printed;
- **(code)**: read in the SDK source of the version named;
- **(docs)**: Microsoft's documentation, not testable in floci-az;
- **(not tested)**: an inference.

The objects themselves (users, app registrations, service principals, managed identities, the three
permission systems) are described in [azure.md §4](azure.md#4-identity). Earlier floci-az checks are
in [azure-local-lab.md](azure-local-lab.md) §1, §5, §10–12. This file is about the flows between
them.

---

## 0. The short answers

**"Does a user sign in and then give a service principal permission, with the user's details, to
make the calls?"** No. Those are two separate things, and neither hands the user's details to the
service principal:

1. **A user signing in through an app gets a token for the user** (§3). The token's `oid` is the
   user, `scp` lists what the app may do *for* the user, and `azp` names the app. Calls made with it
   are the user's calls: Azure checks the **user's** role assignments (§5). The app never sees the
   password; with the authorization code flow it only ever holds the user's tokens.
2. **Granting is a separate API call by someone allowed to grant** (§4). An admin (here Alice) calls
   ARM with **her own** token and creates a role assignment: *this principal* (the service
   principal's object id) gets *this role* at *this scope*. ARM records who did it (`createdBy` =
   Alice's `oid`). Nothing about Alice goes to the service principal.
3. **After that the service principal signs in as itself** (§6) with its own secret, certificate or
   federated token. Its token's `oid` is the service principal, there is no user in it, and Azure
   checks the **service principal's** role assignments. The admin who granted the role isn't
   involved any more.

The one flow where an app passes a user's identity on is **on-behalf-of** (§8): an API that got a
user's token swaps it for a token to call the next API, still as that user, not as itself.

**"What happens when an app uses a service principal?"** The app proves it is the app (client ID +
secret, certificate, or federated assertion; or the platform for a managed identity), Entra ID
returns a token whose `oid` is the service principal's object id and whose `idtyp` is `app`, and
every Azure service decides access by looking up role assignments for that `oid` at the target's
scope (§6, §7, §10).

```text
 ┌─────────────────┐  ┌────────────┐      ┌──────────┐    ┌────────────────┐   ┌───────────────┐
 │ Alice (browser) │  │ orders-web │      │ Entra ID │    │ ARM, Key Vault │   │ orders-worker │
 └───────┬─────────┘  └─────┬──────┘      └────┬─────┘    └───────┬────────┘   └──────┬────────┘
         │                  │                  │                  │                   │
         │ 1 sign in        │                  │                  │                   │
         │─────────────────►│                  │                  │                   │
         │                  │                  │                  │                   │
         │                  │ 2 code+secret    │                  │                   │
         │                  │─────────────────►│                  │                   │
         │                  │                  │                  │                   │
         │                  │ 3 Alice's token  │                  │                   │
         │                  │◄─────────────────│                  │                   │
         │                  │                  │                  │                   │
         │                  │ 4 assign role    │                  │                   │
         │                  │──────────────────┼─────────────────►│                   │
         │                  │                  │                  │                   │
         │                  │                  │                  │ 5 stored:         │
         │                  │                  │                  │   principal =     │
         │                  │                  │                  │   worker oid,     │
         │                  │                  │                  │   createdBy =     │
         │                  │                  │                  │   Alice oid       │
         │                  │                  │                  │                   │
         │                  │                  │ 6 id+secret      │                   │
         │                  │                  │◄─────────────────┼───────────────────│
         │                  │                  │                  │                   │
         │                  │                  │ 7 worker token   │                   │
         │                  │                  │──────────────────┼──────────────────►│
         │                  │                  │                  │                   │
         │                  │                  │                  │ 8 GET secret      │
         │                  │                  │                  │◄──────────────────│
         │                  │                  │                  │                   │
         │                  │                  │                  │ 9 roles of        │
         │                  │                  │                  │   token oid?      │
         │                  │                  │                  │                   │
```

| # | What | Whose token | Section |
|---|---|---|---|
| 1–3 | Alice signs in through `orders-web`; the app redeems the code with its secret and gets **Alice's** token | Alice's (`oid` = Alice, `azp` = orders-web) | §3 |
| 4–5 | `orders-web`, as Alice, creates a role assignment for `orders-worker`'s service principal | Alice's | §4 |
| 6–7 | `orders-worker` signs in as itself | the worker's (`oid` = its service principal, `idtyp: app`) | §6 |
| 8–9 | `orders-worker` reads a secret; Key Vault checks the role assignments of the token's `oid` | the worker's | §6, §10 |

---

## 1. The cast

| Who | Kind | Ids in the lab | Credential |
|---|---|---|---|
| Alice | user, the admin | object id `11111111-aaaa-…-0001`, `alice@contoso.test` | password |
| Bob | user, member of `orders-readers` | object id `22222222-bbbb-…-0002`, `bob@contoso.test` | password |
| `orders-readers` | security group | `cccccccc-…-000c` | — |
| `orders-web` | app registration + service principal: a web app that signs users in | appId (client id) `a1111111-…-000a` | a client secret |
| `orders-worker` | app registration + service principal: a daemon that acts as itself | appId `b1111111-…-000b`; its tokens' `oid` `b0000000-…-000b` | a client secret |
| `orders-id` | user-assigned managed identity | created in §4; `clientId` and `principalId` assigned by floci | none you can see |

Three ids per app, and which one goes where (from [azure.md §4](azure.md#where-the-credential-lives-vs-who-signs-in)):

| Id | Used for |
|---|---|
| **appId / client id** | signing in (`client_id=`), `azp`/`appid` in tokens |
| **service principal object id** | role assignments (`principalId`), `oid` in the app's own tokens |
| application object id | managing the app registration in Graph; never in tokens or role assignments |

In Azure the service principal's object id and the application object id are different values. In
this floci-az build the worker's tokens carry the **application object id** as `oid`
(`b0000000-…-000b`, set in the seed file), so that's the value used as `principalId` below.

---

## 2. Lab setup

**floci-az `nightly-11222026`** (revision `0f6d082`), a separate container next to the existing
one, with the strict switches on:

```console
$ docker run -d --name floci-az-idlab -p 127.0.0.1:4588:4577 -v $PWD/seed.json:/seed/seed.json:ro \
    -e FLOCI_AZ_SERVICES_ENTRA_SEED_FILE=/seed/seed.json \
    -e FLOCI_AZ_SERVICES_ENTRA_VALIDATE_CLIENT_CREDENTIALS=true \
    -e FLOCI_AZ_SERVICES_ENTRA_VALIDATE_USER_CREDENTIALS=true \
    -e FLOCI_AZ_SERVICES_ENTRA_VALIDATE_TOKENS=false \
    -e FLOCI_AZ_TLS_ENABLED=true floci/floci-az:nightly
```

| Switch | Effect |
|---|---|
| `VALIDATE_CLIENT_CREDENTIALS` | unknown `client_id` → `AADSTS700016`; wrong secret → `AADSTS7000215` (§6.4) |
| `VALIDATE_USER_CREDENTIALS` | wrong password → `AADSTS50126` |
| `VALIDATE_TOKENS` | ARM checks the bearer token's signature, issuer and audience. **On** for §10.1, **off** for the Java runs, because floci-az gives MSAL's user tokens `aud` = the client id (§11) and ARM would reject them |
| `TLS_ENABLED` | HTTPS on the same port; MSAL for Java only accepts an `https` authority |

What 0.16.0 lacked and this build has: `Microsoft.Authorization` (role definitions and role
assignments), and a startup **seed file** for users, groups and app registrations with real
passwords and secrets:

```json
{
  "applications": [
    {"id": "a0000000-0000-0000-0000-00000000000a", "appId": "a1111111-0000-0000-0000-00000000000a",
     "displayName": "orders-web", "clientSecret": "orders-web-secret-dev-only"},
    {"id": "b0000000-0000-0000-0000-00000000000b", "appId": "b1111111-0000-0000-0000-00000000000b",
     "displayName": "orders-worker", "clientSecret": "orders-worker-secret-dev-only"}
  ],
  "users": [
    {"id": "11111111-aaaa-0000-0000-000000000001", "userPrincipalName": "alice@contoso.test", "displayName": "Alice (admin)",
     "accountEnabled": true, "passwordProfile": {"password": "alice-dev-only-Pa55", "forceChangePasswordNextSignIn": false}},
    {"id": "22222222-bbbb-0000-0000-000000000002", "userPrincipalName": "bob@contoso.test", "displayName": "Bob",
     "accountEnabled": true, "passwordProfile": {"password": "bob-dev-only-Pa55", "forceChangePasswordNextSignIn": false}}
  ],
  "groups": [
    {"id": "cccccccc-0000-0000-0000-00000000000c", "displayName": "orders-readers", "securityEnabled": true,
     "members": ["22222222-bbbb-0000-0000-000000000002"]}
  ]
}
```

**What floci-az does and doesn't check** (its docs, and §10–11 here):

| | floci-az nightly |
|---|---|
| user passwords, client secrets | checked (with the switches above) |
| token signature, issuer, audience at ARM | checked with `VALIDATE_TOKENS` |
| role assignments | **stored, not enforced**: "an assignment grants nothing and its absence denies nothing" |
| on-behalf-of grant | not implemented (`AADSTS70003`, §8) |
| token checks at Key Vault and other data planes | none: any bearer token is accepted |

So the lab shows authentication and the grants exactly, and authorization only as the data Azure
would evaluate. The evaluation itself is from Microsoft's docs (§10).

**The client:** azure-identity **1.19.0**, MSAL4J **1.26.0**, azure-core 1.61.0 with the JDK
`HttpClient` transport (azure-core-http-jdk-httpclient 1.0.4), Java 25. All traffic goes through a
small logging HTTPS proxy (`https://127.0.0.1:4578` → floci-az on `:4588`) that records each
exchange in full. In the output below:

- **nothing is cut or hidden:** secrets, passwords, codes, PKCE verifiers, refresh tokens and every
  JWT appear as they went over the wire. They are local, throwaway values;
- **every JWT** in a response is decoded in a `json` block after the exchange (header, then
  claims);
- **a bearer token sent again** in a later request is written as its name, `$ALICE_TOKEN`,
  `$WORKER_ARM_TOKEN` and so on, given where it was issued and decoded;
- **form bodies** are shown URL-decoded, one parameter per line starting with `&` (on the wire they
  are one line); JSON bodies are indented;
- **headers:** all are shown, in the order sent, except `Content-Length`, `Connection` and `Date`.
  The MSAL telemetry headers (`client-request-id`, `x-client-*`, `x-ms-lib-capability`) are
  MSAL4J's own. Two device details were removed: the `x-client-OS` header (the machine's OS
  name) and the OS name and version that the Azure SDK puts after the Java version in its
  `User-Agent`;
- **responses longer than 60 lines** are folded; click to open them.

Each section quotes the part of the Java program that ran.

---

## 3. A user signs in through an app (authorization code + PKCE)

What a web app does when Alice clicks "Sign in". This is MSAL4J directly, as a Spring or servlet
app uses it (azure-identity's `AuthorizationCodeCredential` wraps the same MSAL call). **(lab)**

```java
ConfidentialClientApplication app = ConfidentialClientApplication
    .builder(WEB_APP, ClientCredentialFactory.createFromSecret(WEB_SECRET))   // orders-web's client id + secret
    .authority(HOST + "/" + TENANT + "/")
    .instanceDiscovery(false)                     // don't ask login.microsoftonline.com to validate the host
    .build();

// the browser step: redirect the user to /authorize; Entra signs them in and redirects back with ?code=
String verifier = b64url(new SecureRandom().generateSeed(32));
String challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)));
Set<String> scopes = Set.of("https://management.azure.com/user_impersonation");
AuthorizationRequestUrlParameters ap = AuthorizationRequestUrlParameters
    .builder("https://app.local/callback", scopes)
    .codeChallenge(challenge).codeChallengeMethod("S256").loginHint(upn).state("st-1").nonce("n-1").build();
URI authorize = URI.create(app.getAuthorizationRequestUrl(ap).toString());
//   ... the lab follows the redirect with a plain HTTP client and reads ?code= from Location ...

// the server-side step: redeem the code, proving the app with its secret and the PKCE verifier
IAuthenticationResult alice = app.acquireToken(AuthorizationCodeParameters
    .builder(code, URI.create("https://app.local/callback"))
    .scopes(scopes).codeVerifier(verifier).build()).get();
```

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?X-AnchorMailbox=upn%3Aalice%40contoso.test&login_hint=alice%40contoso.test&scope=openid+profile+offline_access+https%3A%2F%2Fmanagement.azure.com%2Fuser_impersonation&response_type=code&redirect_uri=https%3A%2F%2Fapp.local%2Fcallback&code_challenge_method=S256&state=st-1&nonce=n-1&code_challenge=gshLl-P-uYQQi8KRjDqSDcqsLO4gZo8vMMBd_2uGUf4&client_id=a1111111-0000-0000-0000-00000000000a&response_mode=form_post HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
```

```http
HTTP/1.1 302 Found
Location: https://app.local/callback?code=f8d9a2f9-9d98-4af2-a655-3e31478c5ba7&state=st-1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
return-client-request-id: true
client-request-id: d4d775bb-8c1a-4ec5-b1cb-581d90f2dbff
x-client-current-telemetry: 5|831,0,,0,0|
x-client-last-telemetry: 5|0|||
x-client-VER: 1.26.0
x-client-SKU: MSAL.Java
x-ms-lib-capability: retry-after, h429
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: Java/25.0.5.1
Host: 127.0.0.1:4578
Accept: */*

client_info=1
&code=f8d9a2f9-9d98-4af2-a655-3e31478c5ba7
&redirect_uri=https://app.local/callback
&grant_type=authorization_code
&code_verifier=B13o7h5Lz2aJbXdi2HhTHJ3iYv3hKOcoIXlwK5JyZfw
&scope=openid profile offline_access https://management.azure.com/user_impersonation
&client_id=a1111111-0000-0000-0000-00000000000a
&client_secret=orders-web-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/user_impersonation",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjE3LCJpYXQiOjE3OTYzNTkwMTgsIm5iZiI6MTc5NjM1OTAxOCwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoib3BlbmlkIHByb2ZpbGUgaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1dGkiOiI1Wl9fS1drdnA2eFo5UGlsN0FQeG5BIn0.kHJYKlovZ95L5Th9ykozSwatI1L0WOOegvUmrNS6b8wDyAtdKY00Ud7HkPyvy_KlkJzsqTzGuUWcCCStA7y5tWrqahrVUTB-lsHxv34T8jLYsAoF7m7NlZhOanAf88IykkgKl4truW9O8k4899racC9NCxmWAW2PR_Vy71f5cgdJ4ek2dpAPtojNSDG24oALxcv952cAmCzlQNiipeZygrrNp2Lvk3YGQRzQKOp_wLwAxbDEWS3QdhBdN3GmGloUgwu-N-ZCr6dPrlGe9Oa60J511Vj5TYprUdbCBGmRumQGrL_X5FkG-nwFpqm89-TYZIwYGQtMcVtnZknnSe_SjQ",
  "refresh_token": "zrHP3fIdiogV75BR9SvPlDdAJ0fHkT7jnFSGTzbN0P4",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjE3LCJpYXQiOjE3OTYzNTkwMTgsIm5iZiI6MTc5NjM1OTAxOCwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJub25jZSI6Im4tMSIsIm5hbWUiOiJBbGljZSAoYWRtaW4pIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiYWxpY2VAY29udG9zby50ZXN0IiwidXRpIjoiaXdHR0xJWS1nMzVfMVFONU9kS0g4QSJ9.a3qEKZO3P0LoN-qVuNbfJnPP2fa9V5WAcEWCD5lYJa8LnY7gNLqSp_20D81PX6rl266vnWu4fdJPBEZaZl8YyqWVdskdZrTaZzWyj2YfEllY1f_JHPd42PlLMG27RQ8ikQn0KCiyR813d_um57D3riVEhiKNj0Lw0oM4r_ldik7t0uKUjn9-fRNoYxHVtyJtpZ4kYKTXFQvX5ZrDqMdkUZ5o1_sk0sgVLxZaEzo1fPCR2eEN1fXCOKsbPSOOYv17ONyGLe_QMg0cuO0yxHxi0Gqq3-J-twMrejO4jpC-qHStpl-5zOOS2pZLrzn3cQJVQKFOVSdSIPIcsv9lJ08bsg",
  "client_info": "eyJ1aWQiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJ1dGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIn0"
}
```

The `access_token` (`$ALICE_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362617,
  "iat": 1796359018,
  "nbf": 1796359018,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "openid profile https://management.azure.com/user_impersonation",
  "preferred_username": "alice@contoso.test",
  "uti": "5Z__KWkvp6xZ9Pil7APxnA"
}
```

The `id_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362617,
  "iat": 1796359018,
  "nbf": 1796359018,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/user_impersonation",
  "nonce": "n-1",
  "name": "Alice (admin)",
  "preferred_username": "alice@contoso.test",
  "uti": "iwGGLIY-g35_1QN5OdKH8A"
}
```

What the exchange shows:

- **Two parties authenticate in one exchange.** Alice proves who she is at `/authorize` (floci-az
  has no login page and signs in the `login_hint` user; Azure would show its sign-in page, MFA and
  Conditional Access **(docs)**). The app proves who *it* is at `/token` with `client_secret`, and
  binds the code to itself with `code_verifier` (PKCE) and `redirect_uri`.
- **The token is Alice's.** `oid` and `sub` are Alice; `preferred_username` is her UPN; `scp` is the
  delegated scope `user_impersonation` ("act as the user in ARM"); `azp` is the app that asked. There
  is no `idtyp: app` and no `roles`.
- **The app never saw a password.** What it holds is Alice's access token, her ID token (`nonce`
  echoed, for the app's own sign-in) and a refresh token (because MSAL always adds
  `offline_access`, **(code)**: `AbstractMsalAuthorizationGrant.COMMON_SCOPES = openid, profile,
  offline_access`).
- **`scp` is a ceiling, not a grant.** It says the app may call ARM *as Alice*. What Alice may do in
  ARM is decided by Alice's role assignments (§10). In Azure, before any of this, a user or an admin
  must have **consented** to `orders-web` using `user_impersonation`; that consent is recorded on
  `orders-web`'s service principal **(docs)**. floci-az doesn't model consent.

---

## 4. An admin grants roles (with her own token)

Alice, signed in through `orders-web`, creates the resources and then the role assignments. Every
request carries **Alice's** token. azure-core's `BearerTokenAuthenticationPolicy` adds it. **(lab)**

```java
/** An azure-core pipeline that gets a token from `cred` for `scope` and sends it as a Bearer header. */
static HttpPipeline pipeline(TokenCredential cred, String scope) {
    return new HttpPipelineBuilder().policies(new BearerTokenAuthenticationPolicy(cred, scope)).build();
}
/** A TokenCredential that returns a token we already hold: here, Alice's from MSAL. */
static TokenCredential fixed(String token) {
    return ctx -> Mono.just(new AccessToken(token, OffsetDateTime.now().plusMinutes(50)));
}

HttpPipeline asAlice = pipeline(fixed(alice.accessToken()), "https://management.azure.com/.default");
```

`BearerTokenAuthenticationPolicy.processSync` (azure-core 1.61.0) **(code)**: it refuses plain
HTTP, sets the header, and on a `401` with a `WWW-Authenticate` challenge (e.g. a claims challenge)
gets a new token and retries once:

```java
public HttpResponse processSync(HttpPipelineCallContext context, HttpPipelineNextSyncPolicy next) {
    if (!"https".equals(context.getHttpRequest().getUrl().getProtocol())) {
        throw LOGGER.logExceptionAsError(
            new RuntimeException("token credentials require a URL using the HTTPS protocol scheme"));
    }
    HttpPipelineNextSyncPolicy nextPolicy = next.clone();

    authorizeRequestSync(context);
    HttpResponse httpResponse = next.processSync();
    String authHeader = httpResponse.getHeaderValue(HttpHeaderName.WWW_AUTHENTICATE);
    if (httpResponse.getStatusCode() == 401 && authHeader != null) {
        if (authorizeRequestOnChallengeSync(context, httpResponse)) {
            httpResponse.close();
            return nextPolicy.processSync();
        } else {
            return httpResponse;
        }
    }
    return httpResponse;
}
```

### 4.1 Creating the resources (lab)

A resource group, a Key Vault in RBAC mode (`enableRbacAuthorization: true`) and a user-assigned
managed identity. Azure returns the identity's two ids: `principalId` (its service principal's
object id: what role assignments use) and `clientId` (what code passes to get a token as it).

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg",
  "name": "orders-rg",
  "type": "Microsoft.Resources/resourceGroups",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv?api-version=2023-07-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "sku": {
      "family": "A",
      "name": "standard"
    },
    "enableRbacAuthorization": true
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv",
  "name": "orders-kv",
  "type": "Microsoft.KeyVault/vaults",
  "location": "westeurope",
  "properties": {
    "vaultUri": "https://orders-kv.vault.azure.net/",
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "sku": {
      "family": "A",
      "name": "standard"
    },
    "provisioningState": "Succeeded",
    "enableSoftDelete": true,
    "accessPolicies": [],
    "enableRbacAuthorization": true
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id",
  "name": "orders-id",
  "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
  "location": "westeurope",
  "tags": {},
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "principalId": "8a4d5c32-a24a-403e-9f78-90b445d574fb",
    "clientId": "d91c2423-43dc-4890-80bf-38db5afa9dc2"
  }
}
```

### 4.2 Granting (lab)

A role assignment is three things: **who** (`principalId`), **what** (`roleDefinitionId`) and
**where** (the URL's scope; it applies there and to everything below). First the role's id, looked
up by name:

```java
call(asAlice, GET, HOST + "/subscriptions/" + SUB + "/providers/Microsoft.Authorization/roleDefinitions"
    + "?api-version=2022-04-01&$filter=roleName%20eq%20%27Key%20Vault%20Secrets%20User%27", null);
// then, for each grant:
call(asAlice, PUT, HOST + scope + "/providers/Microsoft.Authorization/roleAssignments/" + newGuid
    + "?api-version=2022-04-01",
    "{\"properties\":{\"roleDefinitionId\":\"" + roleId + "\",\"principalId\":\"" + principalId
    + "\",\"principalType\":\"ServicePrincipal\"}}");
```

Three grants: `Key Vault Secrets User` on the vault for `orders-worker` and for the managed identity
`orders-id`, and `Reader` on the resource group for the group `orders-readers`.

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions?api-version=2022-04-01&$filter=roleName%20eq%20%27Key%20Vault%20Secrets%20User%27 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
      "type": "Microsoft.Authorization/roleDefinitions",
      "name": "4633458b-17de-408a-b874-0445c86b69e6",
      "properties": {
        "roleName": "Key Vault Secrets User",
        "type": "BuiltInRole",
        "description": "Read secret contents. Only works for key vaults that use the 'Azure role-based access control' permission model.",
        "assignableScopes": [
          "/"
        ],
        "permissions": [
          {
            "actions": [],
            "notActions": [],
            "dataActions": [
              "Microsoft.KeyVault/vaults/secrets/getSecret/action",
              "Microsoft.KeyVault/vaults/secrets/readMetadata/action"
            ],
            "notDataActions": []
          }
        ],
        "createdOn": null,
        "updatedOn": null,
        "createdBy": null,
        "updatedBy": null
      }
    }
  ]
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv/providers/Microsoft.Authorization/roleAssignments/21323512-40d8-30b5-afdb-91115cc18cd4?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
    "principalId": "b0000000-0000-0000-0000-00000000000b",
    "principalType": "ServicePrincipal"
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv/providers/Microsoft.Authorization/roleAssignments/21323512-40d8-30b5-afdb-91115cc18cd4",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "21323512-40d8-30b5-afdb-91115cc18cd4",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
    "principalId": "b0000000-0000-0000-0000-00000000000b",
    "principalType": "ServicePrincipal",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:36:58.886965380Z",
    "updatedOn": "2026-12-04T04:36:58.886965380Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv/providers/Microsoft.Authorization/roleAssignments/b9eb3ede-9911-3479-801d-df361653358a?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
    "principalId": "8a4d5c32-a24a-403e-9f78-90b445d574fb",
    "principalType": "ServicePrincipal"
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv/providers/Microsoft.Authorization/roleAssignments/b9eb3ede-9911-3479-801d-df361653358a",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "b9eb3ede-9911-3479-801d-df361653358a",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
    "principalId": "8a4d5c32-a24a-403e-9f78-90b445d574fb",
    "principalType": "ServicePrincipal",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:36:58.900699838Z",
    "updatedOn": "2026-12-04T04:36:58.900699838Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.Authorization/roleAssignments/c5f6efbd-e289-3fc8-a7da-3d49262d6613?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_TOKEN
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/acdd72a7-3385-48ef-bd42-f606fba81ae7",
    "principalId": "cccccccc-0000-0000-0000-00000000000c",
    "principalType": "Group"
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.Authorization/roleAssignments/c5f6efbd-e289-3fc8-a7da-3d49262d6613",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "c5f6efbd-e289-3fc8-a7da-3d49262d6613",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/acdd72a7-3385-48ef-bd42-f606fba81ae7",
    "principalId": "cccccccc-0000-0000-0000-00000000000c",
    "principalType": "Group",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:36:58.913377838Z",
    "updatedOn": "2026-12-04T04:36:58.913377838Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

What the responses show:

- **The role is data actions only.** `Key Vault Secrets User` has `dataActions`
  `secrets/getSecret/action` and `secrets/readMetadata/action`, and no `actions`. It lets the holder
  read secret values through the vault's data plane, and gives nothing in ARM (it can't even see the
  vault resource).
- **`principalId` is an object id**, of a service principal, a user or a group (`principalType`
  says which). Not an `appId`, and not a user name.
- **`createdBy` is Alice's `oid`**, taken from the bearer token. That's the whole link between the
  admin and the grant: an audit field. The worker's later calls don't involve Alice at all.
- **Who may do this:** in Azure, creating a role assignment needs
  `Microsoft.Authorization/roleAssignments/write` at that scope: Owner, User Access Administrator or
  Role Based Access Control Administrator **(docs)**. floci-az let Alice do it because it checks no
  roles; in Azure, Bob's token would get `403 AuthorizationFailed` here.
- **Granting to a group** (`orders-readers`, `principalType: Group`) gives the role to every member,
  Bob included. Azure expands membership when it evaluates **(docs)**.

---

## 5. The user's own calls (delegated)

The app keeps calling as Alice. For a second resource (Key Vault's data plane, audience
`https://vault.azure.net`) it doesn't send Alice back to `/authorize`. It redeems the **refresh
token** for a token with a different scope. **(lab)**

```java
// the refresh token from the code redemption is in the app's token cache. acquireTokenSilently would
// use it, but its cached "environment" is the host without the port (127.0.0.1), so in this lab it
// connects to :443. Redeem the cached refresh token explicitly instead.
String cache = WEB.tokenCache().serialize();
String rt = cache.replaceAll("(?s).*\"RefreshToken\".*?\"secret\"\\s*:\\s*\"([^\"]+)\".*", "$1");
IAuthenticationResult aliceKv = WEB.acquireToken(RefreshTokenParameters.builder(
    Set.of("https://vault.azure.net/user_impersonation"), rt).build()).get();
call(pipeline(fixed(aliceKv.accessToken()), VAULT), PUT, KV + "/secrets/db-password?api-version=7.5",
    "{\"value\":\"s3cr3t\"}");
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
return-client-request-id: true
client-request-id: 746d640f-a2e2-41cf-b3d5-8ed1c36bc749
x-client-current-telemetry: 5|82,0,,0,0|
x-client-last-telemetry: 5|0|||
x-client-VER: 1.26.0
x-client-SKU: MSAL.Java
x-ms-lib-capability: retry-after, h429
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: Java/25.0.5.1
Host: 127.0.0.1:4578
Accept: */*

refresh_token=zrHP3fIdiogV75BR9SvPlDdAJ0fHkT7jnFSGTzbN0P4
&client_info=1
&grant_type=refresh_token
&scope=openid profile offline_access https://vault.azure.net/user_impersonation
&client_id=a1111111-0000-0000-0000-00000000000a
&client_secret=orders-web-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://vault.azure.net/user_impersonation",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjE4LCJpYXQiOjE3OTYzNTkwMTksIm5iZiI6MTc5NjM1OTAxOSwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoib3BlbmlkIHByb2ZpbGUgaHR0cHM6Ly92YXVsdC5henVyZS5uZXQvdXNlcl9pbXBlcnNvbmF0aW9uIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiYWxpY2VAY29udG9zby50ZXN0IiwidXRpIjoiRGJJdGQtYTNfQkF5RjBBcU8xNUs4QSJ9.U5a4AXvQS4jiPlNaGsyFqS6JgXG5bE8Ji1NUMFpII4UozWcU8fDPl-yXlXmkywxZLrwOQM6eH0y6Ot0z7t-iKKzC4dZulpP9RhOxYwrHXqTMZpCHWMw0qcW71CBvOTqyfsAoo08zUXNZN1E6p1lXuTNbNvi-OvTwQdf4HqpdAOWV6Pm9B4eSC-CwbNMIfiiQ_gOYEyzlYhJ2ukrsWJIqxjLstZcE1e6Gi-GXCiiBX-nC7PQnm7N8IontAIORX2YYqzGGDdZoPafNXz88TNLi1sTDPbcmaKCLXn2O5hEdsOZrYD8B05tZejphOZlNSWV_7RcO7qOiMOUiTQljO0vYag",
  "refresh_token": "kmVZMdeEQuffkn3QDkpTWiKTNmxhh2DEE92dVCw_6RM",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjE4LCJpYXQiOjE3OTYzNTkwMTksIm5iZiI6MTc5NjM1OTAxOSwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly92YXVsdC5henVyZS5uZXQvdXNlcl9pbXBlcnNvbmF0aW9uIiwibmFtZSI6IkFsaWNlIChhZG1pbikiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1dGkiOiJIWW1qSHVkVUxPZUZqYm5fclNoNVFRIn0.XfYkvndxG9Gq1zVjmywKjXX82dejoaYiS_PyH_3q0jXxbco8B8Dm-La99sNL4DvfwmTD78zQ_B4irxxCdKo-ACYXKtGDQxYPqeETDp3_-UUXStkyHOHLZQL59xRXAAAXbipadL1EfnlOyGZZ7sOU26UAUiqrKYASoq89y13SpRPsR_-jZvG1b1pG1EVMcqNUQiDokO5vvX3v0bRvORQi4lN0igyjrQfZym-HCUqIYgCLFw3IWyVCAjQ3ZK7oGAIdXDUp23IwkdkcJlurhJlvZy4X17DKQRpU6VrKk-X4HArT5e1IrOtY4Yb8rk3jqD02bSEgecumrKZ5iW8A9F30aA",
  "client_info": "eyJ1aWQiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJ1dGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIn0"
}
```

The `access_token` (`$ALICE_VAULT_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362618,
  "iat": 1796359019,
  "nbf": 1796359019,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "openid profile https://vault.azure.net/user_impersonation",
  "preferred_username": "alice@contoso.test",
  "uti": "DbItd-a3_BAyF0AqO15K8A"
}
```

The `id_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362618,
  "iat": 1796359019,
  "nbf": 1796359019,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://vault.azure.net/user_impersonation",
  "name": "Alice (admin)",
  "preferred_username": "alice@contoso.test",
  "uti": "HYmjHudULOeFjbn_rSh5QQ"
}
```

```http
PUT /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $ALICE_VAULT_TOKEN
Content-Type: application/json

{
  "value": "s3cr3t"
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/ed336d06c7724b538cd1b0b5a949997b",
  "attributes": {
    "enabled": true,
    "created": 1796359020,
    "updated": 1796359020,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

- **Still Alice.** Same `oid`, new `scp` (`vault.azure.net/user_impersonation`). One sign-in, tokens
  for several APIs, each scoped to one audience.
- **In Azure, Key Vault would check Alice's data-plane role** on the vault (e.g. Key Vault Secrets
  Officer to write). Being Owner of the subscription isn't enough for secret *values* in RBAC mode:
  Owner has `actions: *` but no `dataActions` **(docs)**. floci-az's Key Vault accepts any token.

---

## 6. An app as itself: a service principal with a secret

`orders-worker` has no user. It signs in with its own client id and secret: the **client
credentials** grant. **(lab)**

```java
ClientSecretCredential worker = new ClientSecretCredentialBuilder()
    .tenantId(TENANT).clientId(WORKER_APP).clientSecret(WORKER_SECRET)
    .authorityHost(HOST).disableInstanceDiscovery().build();

call(pipeline(worker, "https://management.azure.com/.default"), GET, HOST + "/subscriptions/" + SUB
    + "/providers/Microsoft.Authorization/roleAssignments?api-version=2022-04-01"
    + "&$filter=assignedTo('" + WORKER_OID + "')", null);
call(pipeline(worker, "https://vault.azure.net/.default"), GET, KV + "/secrets/db-password?api-version=7.5", null);
```

Inside azure-identity, `ClientSecretCredential.getToken` ends in `IdentityClient` **(code, 1.19.0)**:

```java
public Mono<AccessToken> authenticateWithConfidentialClient(TokenRequestContext request) {
    return getConfidentialClientInstance(request).getValue().flatMap(confidentialClient -> Mono.fromFuture(() -> {
        ClientCredentialParameters.ClientCredentialParametersBuilder builder
            = buildConfidentialClientParameters(request);
        return confidentialClient.acquireToken(builder.build());
    })).map(MsalToken::new);
}

private ClientCredentialParameters.ClientCredentialParametersBuilder
    buildConfidentialClientParameters(TokenRequestContext request) {
    ClientCredentialParameters.ClientCredentialParametersBuilder builder
        = ClientCredentialParameters.builder(new HashSet<>(request.getScopes()))
            .tenant(IdentityUtil.resolveTenantId(tenantId, request, options));
    if (clientAssertionSupplier != null) {          // ClientAssertionCredential, WorkloadIdentityCredential
        builder.clientCredential(ClientCredentialFactory.createFromClientAssertion(clientAssertionSupplier.get()));
    } else if (clientAssertionSupplierWithHttpPipeline != null) {
        builder.clientCredential(ClientCredentialFactory
            .createFromClientAssertion(clientAssertionSupplierWithHttpPipeline.apply(getPipeline())));
    }
    if (request.isCaeEnabled() && request.getClaims() != null) {
        ClaimsRequest claimsRequest = ClaimsRequest.formatAsClaimsRequest(request.getClaims());
        builder.claims(claimsRequest);
    }
    return builder;
}
```

So a secret, a certificate and a federated token (Workload Identity) are the same MSAL call with a
different client credential. Only `client_secret=` vs `client_assertion=` changes on the wire.

### 6.1 The token, and the worker's role assignments (lab)

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: dddec04c-bf47-404a-bb27-39c1d12142f0
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|800,f24a2243-abe1-42ad-91b4-524ede25cd61||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

claims={"access_token":{"xms_cc":{"values":["CP1"]}}}
&client_info=1
&grant_type=client_credentials
&scope=https://management.azure.com/.default openid profile offline_access
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=orders-worker-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYjAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwiYXVkIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2MjYyMSwiaWF0IjoxNzk2MzU5MDIyLCJuYmYiOjE3OTYzNTkwMjIsIm9pZCI6ImIwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImIxMTExMTExLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsImlkdHlwIjoiYXBwIiwidXRpIjoickNiX3pNNHNPLVBzd0pqSHRrVUhRZyJ9.CoLzXlEvZkZpVEhqFmN6-CpJeR6rZ1yVbjtlxmVUab0xx27xrZJPSwnuYnUa19YoyW_vgB9NQAT_s74zUH0jiucUrViRh7LNHV2KVFxYNfUgYeh7L9eoUF9X5fSgnTEPBq2UYOGrxNWncySpkdFz0tiT9A3aRv9gM4-U2028vr7fq5y2ND11Hp7zzp9KbvthXPVnKDt8NbHd4IXff0iXu2zkomoh_jsbAMzGfqepH89Yow3b0BApl9bi3sIjEziaqV6rLHMXLnuqKmzV3UGyzJAza0dl9mpijglo0dxAIvni86q9tvYzPe0xGF4r9gl-gXnknPHu5rFyuyxz_-rDSQ"
}
```

The `access_token` (`$WORKER_ARM_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "b0000000-0000-0000-0000-00000000000b",
  "aud": "https://management.azure.com",
  "exp": 1796362621,
  "iat": 1796359022,
  "nbf": 1796359022,
  "oid": "b0000000-0000-0000-0000-00000000000b",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "b1111111-0000-0000-0000-00000000000b",
  "idtyp": "app",
  "uti": "rCb_zM4sO-PswJjHtkUHQg"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleAssignments?api-version=2022-04-01&$filter=assignedTo('b0000000-0000-0000-0000-00000000000b') HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $WORKER_ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv/providers/Microsoft.Authorization/roleAssignments/21323512-40d8-30b5-afdb-91115cc18cd4",
      "type": "Microsoft.Authorization/roleAssignments",
      "name": "21323512-40d8-30b5-afdb-91115cc18cd4",
      "properties": {
        "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
        "principalId": "b0000000-0000-0000-0000-00000000000b",
        "principalType": "ServicePrincipal",
        "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.KeyVault/vaults/orders-kv",
        "condition": null,
        "conditionVersion": null,
        "createdOn": "2026-12-04T04:36:58.886965380Z",
        "updatedOn": "2026-12-04T04:36:58.886965380Z",
        "createdBy": "11111111-aaaa-0000-0000-000000000001",
        "updatedBy": "11111111-aaaa-0000-0000-000000000001",
        "delegatedManagedIdentityResourceId": null,
        "description": null
      }
    }
  ]
}
```

- **The token has no user.** `oid` is the service principal, `idtyp: app`, no `scp`, no
  `preferred_username`. `azp` is the worker's client id.
- **`aud` is the resource from `scope=…/.default`.** `/.default` means "whatever this app has been
  granted on that resource": in Azure, admin-consented app roles appear as a `roles` claim **(docs)**.
  The worker has none here.
- **The assignment Alice made is the worker's.** Listing with `assignedTo('<worker oid>')` returns
  it, `createdBy` still Alice. That's how to answer "what can this app do?": list role assignments
  for its **object id**.
- **`claims={"access_token":{"xms_cc":{"values":["CP1"]}}}`** in the request: the client says it
  can handle Continuous Access Evaluation (CAE) challenges. It was sent when the token was requested
  through `BearerTokenAuthenticationPolicy`, which enables CAE on its token requests, and not by the
  direct `getTokenSync` calls in §6.3 and §9 **(lab)**.

### 6.2 Reading the secret (lab)

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: f9196bc7-532e-4c70-a2f6-a637097749e7
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|800,59aeee86-9b94-4fc6-a10e-9579a9f2ce42||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

claims={"access_token":{"xms_cc":{"values":["CP1"]}}}
&client_info=1
&grant_type=client_credentials
&scope=openid profile offline_access https://vault.azure.net/.default
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=orders-worker-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYjAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwiYXVkIjoib3BlbmlkIiwiZXhwIjoxNzk2MzYyNjIyLCJpYXQiOjE3OTYzNTkwMjMsIm5iZiI6MTc5NjM1OTAyMywib2lkIjoiYjAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYjExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiJEekdqQmdyeGlTU1Vrd01fSVF2RjVRIn0.M-bEYda0BTDWu6vCIq_s_ZnI2pv9zbFV6a2YPKvD9HfWb4bwM7PWAtf2iDyAJQFDLMxV4yg3CkUBaX9HiOoq9Zam2Z6NbFiybwIp_Sua8gl_2OCPu3MFPGMbKemUkK1cjuY67WH8X-uYo1dbPCUQt4OyfMoEjTnxq8SnILZOMr27QYYdlM4djtC16lV_r-4kulN2_P2mtKkKSyBie41zNp9UM9aQO1DBkhl_gyCVCtvRC3GPH-KgDJEvY5YeH2A7BHiOvQ6RVy0PyphXErTysAGq_mi6X9oJXRlLj5Tp0cSRYhJJ4y-CNIwrO-xj_Cl1uTVx2cxOn0VooFPokkoZ3Q"
}
```

The `access_token` (`$WORKER_VAULT_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "b0000000-0000-0000-0000-00000000000b",
  "aud": "openid",
  "exp": 1796362622,
  "iat": 1796359023,
  "nbf": 1796359023,
  "oid": "b0000000-0000-0000-0000-00000000000b",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "b1111111-0000-0000-0000-00000000000b",
  "idtyp": "app",
  "uti": "DzGjBgrxiSSUkwM_IQvF5Q"
}
```

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $WORKER_VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/ed336d06c7724b538cd1b0b5a949997b",
  "attributes": {
    "enabled": true,
    "created": 1796359020,
    "updated": 1796359020,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

`aud: openid` is a floci-az shortcut, not Azure's behaviour. MSAL4J adds `openid profile
offline_access` to **every** request's `scope`, and floci-az takes the first scope as the audience.
Entra issues the token for the resource in `…/.default` (not tested here). floci-az's Key Vault
accepted it anyway.

### 6.3 A wrong secret (lab)

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: 3aa7943c-3782-4109-aa5c-5950c6c66f94
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|800,9ecd9853-1676-42bc-9d01-69ccce09b3ac||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

grant_type=client_credentials
&client_info=1
&scope=https://management.azure.com/.default openid profile offline_access
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=not-the-secret
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json

{
  "error": "invalid_client",
  "error_description": "AADSTS7000215: Invalid client secret provided. Ensure the secret being sent in the request is the client secret value, not the client secret ID, for a secret added to app 'b1111111-0000-0000-0000-00000000000b'.\r\nTrace ID: 85841efa-8bc3-4d15-b99d-9523f773e2b6\r\nCorrelation ID: 037cf2f4-b9fa-4918-93ec-431cb835b0d0\r\nTimestamp: 2026-12-04 04:37:04Z",
  "error_codes": [
    7000215
  ],
  "timestamp": "2026-12-04 04:37:04Z",
  "trace_id": "85841efa-8bc3-4d15-b99d-9523f773e2b6",
  "correlation_id": "037cf2f4-b9fa-4918-93ec-431cb835b0d0",
  "error_uri": "https://login.microsoftonline.com/error?code=7000215"
}
```

The SDK raises it as an exception. The program's output, with the secret it sent (`not-the-secret`)
visible in the request above:

```text
EXCEPTION RuntimeException: java.util.concurrent.ExecutionException: com.microsoft.aad.msal4j.MsalServiceException: AADSTS7000215: Invalid client secret provided. Ensure the secret being sent in the request is the client secret value, not the client secret ID, for a secret added to app 'b1111111-0000-0000-0000-00000000000b'.
Trace ID: 85841efa-8bc3-4d15-b99d-9523f773e2b6
Correlation ID: 037cf2f4-b9fa-4918-93ec-431cb835b0d0
Timestamp: 2026-12-04 04:37:04Z
```

---

## 7. An app as itself: a managed identity

Same idea, no secret in the app. On App Service, Functions or Container Apps the platform sets two
environment variables, and the SDK calls a local endpoint with a header only the platform knows. On
a VM it's IMDS at `169.254.169.254` with `Metadata: true` ([azure.md §4](azure.md#seen-on-the-wire-lab)).
**(lab)**, with the variables set by hand:

```console
$ IDENTITY_ENDPOINT=https://127.0.0.1:4578/msi/token IDENTITY_HEADER=floci-az-msi-secret \
    java ... AzId managed-identity d91c2423-43dc-4890-80bf-38db5afa9dc2        # orders-id's clientId, from §4.1
```

```java
ManagedIdentityCredential mi = new ManagedIdentityCredentialBuilder().clientId(miClientId).build();
call(pipeline(mi, "https://vault.azure.net/.default"), GET, KV + "/secrets/db-password?api-version=7.5", null);
```

How MSAL4J picks the endpoint (`ManagedIdentityClient.getManagedIdentitySource`, 1.26.0) **(code)**:

```java
static ManagedIdentitySourceType getManagedIdentitySource() {
    IEnvironmentVariables environmentVariables = AbstractManagedIdentitySource.getEnvironmentVariables();
    if (!StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.IDENTITY_ENDPOINT)) &&
            !StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.IDENTITY_HEADER))) {
        if (!StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.IDENTITY_SERVER_THUMBPRINT))) {
            return ManagedIdentitySourceType.SERVICE_FABRIC;
        } else {
            return ManagedIdentitySourceType.APP_SERVICE;
        }
    } else if (!StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.MSI_ENDPOINT))) {
        return ManagedIdentitySourceType.CLOUD_SHELL;
    } else if (!StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.IDENTITY_ENDPOINT)) &&
            !StringHelper.isNullOrBlank(environmentVariables.getEnvironmentVariable(Constants.IMDS_ENDPOINT))) {
        return ManagedIdentitySourceType.AZURE_ARC;
    } else {
        return ManagedIdentitySourceType.DEFAULT_TO_IMDS;
    }
}
```

and the App Service request (`AppServiceManagedIdentitySource.createManagedIdentityRequest`):

```java
managedIdentityRequest.baseEndpoint = msiEndpoint;                            // IDENTITY_ENDPOINT
managedIdentityRequest.method = HttpMethod.GET;
managedIdentityRequest.headers.put(SECRET_HEADER_NAME, identityHeader);       // X-IDENTITY-HEADER: IDENTITY_HEADER
managedIdentityRequest.queryParameters.put("api-version", APP_SERVICE_MSI_API_VERSION);   // 2019-08-01
managedIdentityRequest.queryParameters.put("resource", resource);
if (this.idType != null && !StringHelper.isNullOrBlank(this.userAssignedId)) {
    managedIdentityRequest.addUserAssignedIdToQuery(this.idType, this.userAssignedId);  // client_id=...
}
```

```http
GET /msi/token?api-version=2019-08-01&resource=https%3A%2F%2Fvault.azure.net&client_id=d91c2423-43dc-4890-80bf-38db5afa9dc2 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
X-IDENTITY-HEADER: floci-az-msi-secret
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi8iLCJzdWIiOiI4YTRkNWMzMi1hMjRhLTQwM2UtOWY3OC05MGI0NDVkNTc0ZmIiLCJhdWQiOiJodHRwczovL3ZhdWx0LmF6dXJlLm5ldCIsImV4cCI6MTc5NjM2MjYyNCwiaWF0IjoxNzk2MzU5MDI1LCJuYmYiOjE3OTYzNTkwMjUsIm9pZCI6IjhhNGQ1YzMyLWEyNGEtNDAzZS05Zjc4LTkwYjQ0NWQ1NzRmYiIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjEuMCIsImFwcGlkIjoiZDkxYzI0MjMtNDNkYy00ODkwLTgwYmYtMzhkYjVhZmE5ZGMyIiwiaWR0eXAiOiJhcHAiLCJ4bXNfbWlyaWQiOiIvc3Vic2NyaXB0aW9ucy8wMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEvcmVzb3VyY2VHcm91cHMvb3JkZXJzLXJnL3Byb3ZpZGVycy9NaWNyb3NvZnQuTWFuYWdlZElkZW50aXR5L3VzZXJBc3NpZ25lZElkZW50aXRpZXMvb3JkZXJzLWlkIiwidXRpIjoiWnNVVHNqOEpvOVBwaWYyb3A3SjE5USJ9.fyZPTkPFxlHXfqT2O9xOxAstGXY-z5ZcAqxQMQvXBg6lyysx1WAdqTPVKbd2w9WFAFsAQ7ciWYyOzttMHu3kreXeuTMxqrc9HVODXYxhZw4XMowJSvpf_wO8SZlh1hL2eW6OA6UxAF-PUx9zmHcdJyiKZIkc-EqA0-Xdw9tcMdnJdxzZQGFIsWI-jpBhsBmivwc8G7keXmtZVD4JiJzj3mQEXhQn9v4-Rfvf_Z-ZHInHTsOvKaayyjHkz9gw6iDro8E5XXLUEsa0QfGK6v9qUhwxnBXk-gVvR0d17noZCfy4SVJ5bmKyQW1P11P5Aw1exWPpTnaI4HQCXvk3hsqyhw",
  "client_id": "d91c2423-43dc-4890-80bf-38db5afa9dc2",
  "expires_in": "3599",
  "expires_on": "1796362624",
  "resource": "https://vault.azure.net",
  "token_type": "Bearer"
}
```

The `access_token` (`$MI_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "8a4d5c32-a24a-403e-9f78-90b445d574fb",
  "aud": "https://vault.azure.net",
  "exp": 1796362624,
  "iat": 1796359025,
  "nbf": 1796359025,
  "oid": "8a4d5c32-a24a-403e-9f78-90b445d574fb",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "d91c2423-43dc-4890-80bf-38db5afa9dc2",
  "idtyp": "app",
  "xms_mirid": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id",
  "uti": "ZsUTsj8Jo9Ppif2op7J19Q"
}
```

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $MI_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/ed336d06c7724b538cd1b0b5a949997b",
  "attributes": {
    "enabled": true,
    "created": 1796359020,
    "updated": 1796359020,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

- **No secret, no Entra ID call from the app.** One `GET` to the platform's endpoint, authenticated
  by `X-IDENTITY-HEADER`, which the platform puts only into the app's environment.
- **`oid` = the identity's `principalId`** (the value Alice granted Key Vault Secrets User to in §4),
  `appid` = its `clientId`, and `xms_mirid` names the identity's resource. A v1 token: `appid`, not
  `azp`.
- **Same authorization as §6.** For Azure, a managed identity is a service principal; the role
  assignment on its `principalId` is what Key Vault would check.

---

## 8. On-behalf-of: an API calls another API as the user

When `orders-web` is an **API** that a front end calls with Alice's token, and the API in turn needs
to call Key Vault **as Alice**, it can't forward Alice's token (its `aud` is the API, not Key Vault),
and it shouldn't use its own identity (then Key Vault would see the API, not Alice). It exchanges
Alice's token for a new one: the on-behalf-of (OBO) grant. **(lab, code)**

```java
OnBehalfOfCredential obo = new OnBehalfOfCredentialBuilder()
    .tenantId(TENANT).clientId(WEB_APP).clientSecret(WEB_SECRET)
    .userAssertion(alice.accessToken())       // the token the caller sent, with aud = this API
    .authorityHost(HOST).disableInstanceDiscovery().build();
obo.getTokenSync(new TokenRequestContext().addScopes("https://vault.azure.net/user_impersonation"));
```

azure-identity builds MSAL's `OnBehalfOfParameters` (`IdentityClientBase.buildOBOFlowParameters`)
**(code)**:

```java
OnBehalfOfParameters buildOBOFlowParameters(TokenRequestContext request) {
    OnBehalfOfParameters.OnBehalfOfParametersBuilder builder
        = OnBehalfOfParameters.builder(new HashSet<>(request.getScopes()), options.getUserAssertion())
            .tenant(IdentityUtil.resolveTenantId(tenantId, request, options));
    ...
    return builder.build();
}
```

and MSAL4J turns it into the form fields (`OnBehalfOfRequest.createAuthenticationGrant`, 1.26.0):

```java
Map<String, String> params = new LinkedHashMap<>();
params.put(GrantConstants.GRANT_TYPE_PARAMETER, GrantConstants.JWT_BEARER);   // urn:ietf:params:oauth:grant-type:jwt-bearer
params.put(GrantConstants.ASSERTION_PARAMETER, parameters.userAssertion().getAssertion());
params.put("requested_token_use", "on_behalf_of");
```

The run. It starts with a fresh sign-in for Alice (the same two requests as §3), then the exchange:

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?X-AnchorMailbox=upn%3Aalice%40contoso.test&login_hint=alice%40contoso.test&scope=openid+profile+offline_access+https%3A%2F%2Fmanagement.azure.com%2Fuser_impersonation&response_type=code&redirect_uri=https%3A%2F%2Fapp.local%2Fcallback&code_challenge_method=S256&state=st-1&nonce=n-1&code_challenge=uI-S5_fIJrypHiL80MvEG6pDqYfcYcpU-oT5Gq1TGzs&client_id=a1111111-0000-0000-0000-00000000000a&response_mode=form_post HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
```

```http
HTTP/1.1 302 Found
Location: https://app.local/callback?code=0d20372a-7753-4d93-b919-264e514f61e3&state=st-1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
return-client-request-id: true
client-request-id: 79c09e65-0923-40bf-ad17-7153cc17dcf2
x-client-current-telemetry: 5|831,0,,0,0|
x-client-last-telemetry: 5|0|||
x-client-VER: 1.26.0
x-client-SKU: MSAL.Java
x-ms-lib-capability: retry-after, h429
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: Java/25.0.5.1
Host: 127.0.0.1:4578
Accept: */*

client_info=1
&code=0d20372a-7753-4d93-b919-264e514f61e3
&redirect_uri=https://app.local/callback
&grant_type=authorization_code
&code_verifier=xdGjC8lkTUCrFhcpe3UztN64pUDpjNFJ4moQDyFMkjI
&scope=openid profile offline_access https://management.azure.com/user_impersonation
&client_id=a1111111-0000-0000-0000-00000000000a
&client_secret=orders-web-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/user_impersonation",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjI2LCJpYXQiOjE3OTYzNTkwMjcsIm5iZiI6MTc5NjM1OTAyNywib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoib3BlbmlkIHByb2ZpbGUgaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1dGkiOiJ5WTc4UHRxZkV3TW0xOEQ0akIwY1ZnIn0.lXCElqfMOhep69BjwZL2VfbDitseQ0mw4h6XlI9XE1PqorWtRqevfo0lejud1GV9kvxYRY4mrm6E0jCIWda5qsc6k47RPHIGxvbsaoEczjzb2ONzdyK7wrXP9v1Ki-aa3c4k-OFY4QR8_6NppcFiwQMCqcnlOnTszwYfw5anbrWjfGUChMGFZb7euvg9zqe14E_kH7TRFY3ZXPds5z2NKTBfD-OxeyR2rHWv_Qj6Timw4DZmFsljARgtCNQd-0qKik4fEoB-EBDGbOykl2lDJfAcKl-m89y833j2H2-Xr_SLlH38AJ-TpKpcmkD7ixMx65gMvWzmM9YU-NxPfUKVfA",
  "refresh_token": "W_8vlnnJwzZL0aWVtpYUnPOwmvhpQK9fmnkxN77-eg8",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjI2LCJpYXQiOjE3OTYzNTkwMjcsIm5iZiI6MTc5NjM1OTAyNywib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJub25jZSI6Im4tMSIsIm5hbWUiOiJBbGljZSAoYWRtaW4pIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiYWxpY2VAY29udG9zby50ZXN0IiwidXRpIjoiX180UDZTOEpUQXg0aWxEZkZXY3UydyJ9.aw_S1ol50i3u3YjgSKg6R1TSPhWaqyrEQsKGcVb8Gj0nX_WlgddUuapYEhct6Efs0OuykWZzf_O_pOPAM8-4OXB9HDPRi2Uz8Hog_MHzJqLPJwYCcjuKcCO1uI4Nvl13gC4anZd0PO1uVdPcublD49WYvf0C5CkR1DFN0NdtCM-j9y72xXvfHlRqJfyi0C1YRgLs6xe4pcrYnjL1dm2RgOhRB_vqWoMiFaaDXV4yM7vY6qJWx6aYP382Wi3IZA1GnPB8YqJsHpIhyGzdM21BGx3K4vo1_JPiqacHMXmlFfDvaQA7On31TbwzgvvXrOLN252HwJlbU3U73oXMVBPwgg",
  "client_info": "eyJ1aWQiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJ1dGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIn0"
}
```

The `access_token` (`$ALICE_TOKEN_2`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362626,
  "iat": 1796359027,
  "nbf": 1796359027,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "openid profile https://management.azure.com/user_impersonation",
  "preferred_username": "alice@contoso.test",
  "uti": "yY78PtqfEwMm18D4jB0cVg"
}
```

The `id_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362626,
  "iat": 1796359027,
  "nbf": 1796359027,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/user_impersonation",
  "nonce": "n-1",
  "name": "Alice (admin)",
  "preferred_username": "alice@contoso.test",
  "uti": "__4P6S8JTAx4ilDfFWcu2w"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: 7717a1a9-615c-49ac-8142-291d3aeb5105
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

client_info=1
&assertion=eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjI2LCJpYXQiOjE3OTYzNTkwMjcsIm5iZiI6MTc5NjM1OTAyNywib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoib3BlbmlkIHByb2ZpbGUgaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1dGkiOiJ5WTc4UHRxZkV3TW0xOEQ0akIwY1ZnIn0.lXCElqfMOhep69BjwZL2VfbDitseQ0mw4h6XlI9XE1PqorWtRqevfo0lejud1GV9kvxYRY4mrm6E0jCIWda5qsc6k47RPHIGxvbsaoEczjzb2ONzdyK7wrXP9v1Ki-aa3c4k-OFY4QR8_6NppcFiwQMCqcnlOnTszwYfw5anbrWjfGUChMGFZb7euvg9zqe14E_kH7TRFY3ZXPds5z2NKTBfD-OxeyR2rHWv_Qj6Timw4DZmFsljARgtCNQd-0qKik4fEoB-EBDGbOykl2lDJfAcKl-m89y833j2H2-Xr_SLlH38AJ-TpKpcmkD7ixMx65gMvWzmM9YU-NxPfUKVfA
&grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer
&requested_token_use=on_behalf_of
&scope=openid profile offline_access https://vault.azure.net/user_impersonation
&client_id=a1111111-0000-0000-0000-00000000000a
&client_secret=orders-web-secret-dev-only
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "unsupported_grant_type",
  "error_description": "AADSTS70003: grant_type 'urn:ietf:params:oauth:grant-type:jwt-bearer' is not supported in this phase\r\nTrace ID: 70f174a3-1b74-432f-af7c-fd8522d252b0\r\nCorrelation ID: 824c80f4-e9b9-4c80-aa3a-5fd4e29b37f6\r\nTimestamp: 2026-12-04 04:37:07Z",
  "error_codes": [
    70003
  ],
  "timestamp": "2026-12-04 04:37:07Z",
  "trace_id": "70f174a3-1b74-432f-af7c-fd8522d252b0",
  "correlation_id": "824c80f4-e9b9-4c80-aa3a-5fd4e29b37f6",
  "error_uri": "https://login.microsoftonline.com/error?code=70003"
}
```

- **The request is the real one**: `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer`,
  `assertion=<Alice's token>`, `requested_token_use=on_behalf_of`, the new scope, and the **API's own
  client credentials**. Both must be valid: OBO is only for confidential clients.
- **floci-az refuses it** with `AADSTS70003` (grant not supported). In Azure, Entra checks that the
  assertion's `aud` is the calling app, and returns a token with **Alice's** `oid`, `scp` for Key
  Vault, and `azp` = the API **(docs)**. Key Vault then decides on Alice's roles, so the API can't
  read anything Alice can't.
- **Contrast with the app's own identity:** had the API used `ClientSecretCredential` (§6), Key Vault
  would see the API's service principal and its roles, regardless of who the caller was.

---

## 9. `DefaultAzureCredential`: which credential it picks

One credential class for all environments. It tries a fixed list in order and uses the first one
that returns a token. azure-identity 1.19.0, `DefaultAzureCredentialBuilder` **(code)**.
[azure-default-credential.md](azure-default-credential.md) goes further: every builder option, the
chain's rules, and a lab run for each credential, including the IMDS probe and the Azure CLI call.
The chain:

```java
// Default case: full chain (prod + dev)
addProdCredentials(credentials);
addDevCredentials(credentials);
...
private void addProdCredentials(List<TokenCredential> credentials) {
    credentials.add(new EnvironmentCredential(identityClientOptions.clone()));
    credentials.add(getWorkloadIdentityCredential());
    credentials.add(new ManagedIdentityCredential(managedIdentityClientId, managedIdentityResourceId, null,
        identityClientOptions.clone()));
}
private void addDevCredentials(List<TokenCredential> credentials) {
    credentials.add(new IntelliJCredential(tenantId, identityClientOptions.clone()));
    credentials.add(new VisualStudioCodeCredential(tenantId, identityClientOptions.clone()));
    credentials.add(new AzureCliCredential(tenantId, identityClientOptions.clone()));
    credentials.add(new AzurePowerShellCredential(tenantId, identityClientOptions.clone()));
    credentials.add(new AzureDeveloperCliCredential(tenantId, identityClientOptions.clone()));
    credentials.add(new BrokerCredential(tenantId));
}
```

`AZURE_TOKEN_CREDENTIALS=prod`, `dev` or one class name (e.g. `ManagedIdentityCredential`) limits
the chain. `EnvironmentCredential` chooses by which variables are set: `AZURE_CLIENT_SECRET` →
`ClientSecretCredential`; else `AZURE_CLIENT_CERTIFICATE_PATH` → `ClientCertificateCredential`; else
`AZURE_USERNAME` + `AZURE_PASSWORD` → `UsernamePasswordCredential`.

| Where the code runs | Credential that answers | Identity in the token |
|---|---|---|
| a developer laptop, `az login` done | `AzureCliCredential` | **the developer** (a user token) |
| CI with `AZURE_CLIENT_ID` + `AZURE_CLIENT_SECRET` | `EnvironmentCredential` | that app's service principal |
| an AKS Pod with Workload Identity | `WorkloadIdentityCredential` | the federated managed identity / app ([workload-identity.md](workload-identity.md)) |
| App Service, a VM, Container Apps | `ManagedIdentityCredential` | the resource's managed identity |

The same code therefore runs as a **user** on a laptop and as a **service principal** in Azure,
which is why a local test can pass with the developer's broad rights and fail in Azure with the
identity's narrower ones. Run with the worker's variables set **(lab)**:

```console
$ AZURE_TENANT_ID=00000000-0000-0000-0000-000000000002 AZURE_CLIENT_ID=b1111111-0000-0000-0000-00000000000b \
  AZURE_CLIENT_SECRET=orders-worker-secret-dev-only AZURE_AUTHORITY_HOST=https://127.0.0.1:4578 java ... AzId default-chain
token expires 2026-12-04T05:37:17Z
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: 4608e9c4-72fe-4929-a576-dd58f1257230
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5.1)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|800,78909fdf-1784-4d60-8bd9-8f0890c1232d||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

grant_type=client_credentials
&client_info=1
&scope=https://management.azure.com/.default openid profile offline_access
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=orders-worker-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYjAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwiYXVkIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2MjYzNywiaWF0IjoxNzk2MzU5MDM4LCJuYmYiOjE3OTYzNTkwMzgsIm9pZCI6ImIwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImIxMTExMTExLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsImlkdHlwIjoiYXBwIiwidXRpIjoiRWY0cG4tUVFpazBPdVV5SXlWVVFKQSJ9.LES24uCkPNXwiefpcVA8Vl4WdpRYkKf9EU2WoeEeeKBOcGTq441ZDrxDWBXQ-9v3-FnI821ii5atC1ibwR9YAaBBWeuiYrHTJgvPg6rC4EEa1fxDY-KdmHmd5YwEKW0izShFGObZuQ6JiL9dqNHJDzrCaNKRFv2AZ_Sgr1LEzfvOFYw6FdqnasvhFduGC0ONPlAkgkxdmhGDwnKrIH_kP3PQuBm_0RdlhFntjYqmjOv2evRsR_hRXQTVRC1J2kuGtnNUMR1pCln-DW1Tg7img52zyY1_P4zAcu3cP8jJj_4xYLElHB64dflOt-gDpw3uM6UNdJHmCCwMlt9CCB153Q"
}
```

The `access_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "b0000000-0000-0000-0000-00000000000b",
  "aud": "https://management.azure.com",
  "exp": 1796362637,
  "iat": 1796359038,
  "nbf": 1796359038,
  "oid": "b0000000-0000-0000-0000-00000000000b",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "b1111111-0000-0000-0000-00000000000b",
  "idtyp": "app",
  "uti": "Ef4pn-QQik0OuUyIyVUQJA"
}
```

One request: `EnvironmentCredential` answered first, so nothing after it in the chain was tried.

---

## 10. Authorization: what Azure checks when a call arrives

### 10.1 Authentication at ARM (lab, `VALIDATE_TOKENS` on)

Before roles, ARM checks the token itself. With floci-az's token validation on:

**No token:**

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Accept: */*
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json
WWW-Authenticate: Bearer authorization_uri="https://127.0.0.1:4578/", error="invalid_token", error_description="The authentication failed because of missing 'Authorization' header."

{
  "error": {
    "message": "The authentication failed because of missing 'Authorization' header.",
    "code": "AuthenticationFailed"
  }
}
```

**A user token from the v2 endpoint** (floci-az sets `aud` = the client id):

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Accept: */*
Content-Type: application/x-www-form-urlencoded

grant_type=password
&client_id=a1111111-0000-0000-0000-00000000000a
&username=alice@contoso.test
&password=alice-dev-only-Pa55
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/.default",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjU5LCJpYXQiOjE3OTYzNTkwNjAsIm5iZiI6MTc5NjM1OTA2MCwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS8uZGVmYXVsdCIsInByZWZlcnJlZF91c2VybmFtZSI6ImFsaWNlQGNvbnRvc28udGVzdCIsInV0aSI6IjRUaGVaY1NQUDNfZWRtbm96YmJfOVEifQ.Q06CWPjZtXAQueiTddqiO3F-7pva2WD-aYoGTh0cvqNWz1BLf_bdAENySN_JA8yZTwZzGCvQnKQAvTujklaQJW4rlg8EaPDaTQN6nVAxpSTch_iH0RTIrKPB3AB4dsjibLzc4xv3Q_XuyNgtTaTUEbF26x7uBR5aOeO_KdUc8AJD_3PkgDtPcq6sD3HnfiDge64BlmHydWVOKnbO1xKuDID7btH9qWHG6D2eVB9hy3mkwvwAs6ZKbdcAb6_BC7eA_2q_1YAvxQVCV6ikMl64InZPKRTBXIS2k_xi8BBC7Iu_-9FKVyPkCiYpoFgkVJUcZ5fyF9N55leC9P1A_FgbsA"
}
```

The `access_token` (`$ALICE_V2_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362659,
  "iat": 1796359060,
  "nbf": 1796359060,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/.default",
  "preferred_username": "alice@contoso.test",
  "uti": "4TheZcSPP3_edmnozbb_9Q"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_V2_TOKEN
Accept: */*
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json
WWW-Authenticate: Bearer authorization_uri="https://127.0.0.1:4578/", error="invalid_token", error_description="The access token audience is invalid."

{
  "error": {
    "message": "The access token was issued for audience 'a1111111-0000-0000-0000-00000000000a', which this service does not accept.",
    "code": "InvalidAuthenticationTokenAudience"
  }
}
```

**A user token from the v1 endpoint** (`resource=https://management.azure.com/`, so `aud` is ARM):

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/token HTTP/1.1
Host: 127.0.0.1:4578
Accept: */*
Content-Type: application/x-www-form-urlencoded

grant_type=password
&client_id=a1111111-0000-0000-0000-00000000000a
&username=alice@contoso.test
&password=alice-dev-only-Pa55
&resource=https://management.azure.com/
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi8iLCJzdWIiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tLyIsImV4cCI6MTc5NjM2MjY2MSwiaWF0IjoxNzk2MzU5MDYyLCJuYmYiOjE3OTYzNTkwNjIsIm9pZCI6IjExMTExMTExLWFhYWEtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMSIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjEuMCIsImFwcGlkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS8iLCJ1cG4iOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1bmlxdWVfbmFtZSI6ImFsaWNlQGNvbnRvc28udGVzdCIsInV0aSI6ImNQSWtKdVdNLU9JeXR5dHJ4U01WNFEifQ.a8qbOjvk-WP10Hu9VmySvm0zzRmNfuWSLnCzqoTIn5IyhIO0A7Ka1Opm_FbcJUhjZ35ULxWM5IL1NW8g3_Z9sHZYuWbfNoNnH4JkuzfbzESepRTyjLqWOtJKrUdZlrQT5UjRnR1KyYjfDXyIp4ALPnzjCRvHxbSTPJ6EFLCc_0j1OtpiT88V1IbaVlcj17VtqYRbNp5yHeJxp888KIaOfHYyGtCg-wk0SQLWHA7NazQ_MJp7R122Hg2jCDVJ6wcFfUBixMMVKvoF_oITw6WegMugc1CCGlZmnQwb4MYSwr6ZeqHr__NHn9-H-2-SUebkm7C3C4l1XsjFqfAhyg8hAg"
}
```

The `access_token` (`$ALICE_V1_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "https://management.azure.com/",
  "exp": 1796362661,
  "iat": 1796359062,
  "nbf": 1796359062,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/",
  "upn": "alice@contoso.test",
  "unique_name": "alice@contoso.test",
  "uti": "cPIkJuWM-OIytytrxSMV4Q"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_V1_TOKEN
Accept: */*
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": []
}
```

**An app token** (`client_credentials`):

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Accept: */*
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=orders-worker-secret-dev-only
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYjAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBiIiwiYXVkIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2MjY2MiwiaWF0IjoxNzk2MzU5MDYzLCJuYmYiOjE3OTYzNTkwNjMsIm9pZCI6ImIwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImIxMTExMTExLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwYiIsImlkdHlwIjoiYXBwIiwidXRpIjoiU0JCbG9DNEdteW1yRHo4M0EzMTZJQSJ9.JPL6cgM4FZeSGTSB1G6XacN2vx3u8UuYdEEipRmDLFvZv7_Zdf0VkSxJ3HuWv_C4NrkkDtQzpRiyu5-a2Tdx09aFGw4Ivsq7D9TLbE-KxP9Nrad3iodM7tipedx_OigxSy2zRz8a8U8Qi-sc3t73c4TDE9uILDCGZTNs8ZxMOsVOT5LKsdSqZGpZCWMWmc5orkeydD4qan97huEqdqrKYQSySmv4cxG-tNmGsKxXnav5WIB1u0Cyl6fH_qmw9SF7yHNrrvHHq12e0wDmX0DKl3rjxw4x-WMK3gqMxEAqqfgmUj-UsnliVs-vbOB2BOMs48ykE3xzPNwfBTtBR9KJmg"
}
```

The `access_token` (`$WORKER_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "b0000000-0000-0000-0000-00000000000b",
  "aud": "https://management.azure.com",
  "exp": 1796362662,
  "iat": 1796359063,
  "nbf": 1796359063,
  "oid": "b0000000-0000-0000-0000-00000000000b",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "b1111111-0000-0000-0000-00000000000b",
  "idtyp": "app",
  "uti": "SBBloC4GmymrDz83A316IA"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $WORKER_TOKEN
Accept: */*
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": []
}
```

So ARM accepts a token only if it's signed by Entra, from the right issuer, and **for ARM**
(`aud`). A token for Key Vault or for an app can't be replayed against ARM.

### 10.2 Roles (docs; floci-az doesn't enforce them)

After authentication, ARM (and each data plane) evaluates the token's principal against role
assignments **(docs)**:

```text
token oid ──► every role assignment whose principalId is the oid, or a group the oid is in
          ──► keep those whose scope is the target or one of its parents
          ──► union of their roles' actions (control plane) / dataActions (data plane)
          ──► minus deny assignments
          ──► is the requested operation in it?  yes → run it    no → 403 AuthorizationFailed
```

| Caller | Principal checked | Ceiling |
|---|---|---|
| a user directly (portal, `az` CLI) | the user | the user's roles |
| an app with a **delegated** token (§3–5) | the **user** (`oid`) | the user's roles, and only APIs in the token's `scp` |
| an app with an **app** token (§6, §7) | the **service principal** | its roles (and app roles in `roles` for APIs like Graph) |
| an API using **OBO** (§8) | the **user** | the user's roles |

Bob (Reader on `orders-rg` through `orders-readers`) signed in and deleted the managed identity
**(lab)**:

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?X-AnchorMailbox=upn%3Abob%40contoso.test&login_hint=bob%40contoso.test&scope=openid+profile+offline_access+https%3A%2F%2Fmanagement.azure.com%2Fuser_impersonation&response_type=code&redirect_uri=https%3A%2F%2Fapp.local%2Fcallback&code_challenge_method=S256&state=st-1&nonce=n-1&code_challenge=PjruaVOjBCs_MPgZUc0jhjDu3alfY8LgH_iHjaup1CE&client_id=a1111111-0000-0000-0000-00000000000a&response_mode=form_post HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
```

```http
HTTP/1.1 302 Found
Location: https://app.local/callback?code=f12098a9-d31a-4bbb-86d4-a929a9fbf44c&state=st-1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
return-client-request-id: true
client-request-id: bf107751-cf73-4e2c-b420-a037661a45a5
x-client-current-telemetry: 5|831,0,,0,0|
x-client-last-telemetry: 5|0|||
x-client-VER: 1.26.0
x-client-SKU: MSAL.Java
x-ms-lib-capability: retry-after, h429
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: Java/25.0.5.1
Host: 127.0.0.1:4578
Accept: */*

client_info=1
&code=f12098a9-d31a-4bbb-86d4-a929a9fbf44c
&redirect_uri=https://app.local/callback
&grant_type=authorization_code
&code_verifier=b5pXIx9jVkjPHb5muwa-sQXIppmZ5AC-kUGGKv2pLoQ
&scope=openid profile offline_access https://management.azure.com/user_impersonation
&client_id=a1111111-0000-0000-0000-00000000000a
&client_secret=orders-web-secret-dev-only
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/user_impersonation",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMjIyMjIyMjItYmJiYi0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjM5LCJpYXQiOjE3OTYzNTkwNDAsIm5iZiI6MTc5NjM1OTA0MCwib2lkIjoiMjIyMjIyMjItYmJiYi0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoib3BlbmlkIHByb2ZpbGUgaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJib2JAY29udG9zby50ZXN0IiwidXRpIjoiTERKSEZYNUpJSktVdWlrZUdkbDB6USJ9.OxFaZ6kZSZuLkNO7EW5VscSFTiBpMRoScL8fcNW6ZRX1G8bO-tv1C79HGtg6R8UJGnaw5Ya2SKj0XmPEizJezTxqIXlyraVXLo441mAKHHuXkMfCKzMmwzp-C0gjkjPn3Cvv5St0KAey6hd3iQKPQMCtPISAVJH1JmWzejFgggamVpSnbUDFm40uYKXFNbFhEHzu23z-YnXoazRIrN7_U9EgdP7c8EbQ6yHxFiQzoKrebbNhc-2tAjQ-OYwjkdfKQxKvvklJD6Iz2Lujr9HHPioUI7cLLeYJORylVxDOgMO4b06yD-uH2jrqEcOg1h9Kvc3Yrx_3hwY7_TaTUWde3A",
  "refresh_token": "wLnSoHL2KfJRhnGkTYfH5PH_2ILKTzlPaIr4TFrFylw",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6InNQaUxycVozWU9ubTJSeGo3MkZ0cFJRaCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiMjIyMjIyMjItYmJiYi0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwiYXVkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwiZXhwIjoxNzk2MzYyNjM5LCJpYXQiOjE3OTYzNTkwNDAsIm5iZiI6MTc5NjM1OTA0MCwib2lkIjoiMjIyMjIyMjItYmJiYi0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS91c2VyX2ltcGVyc29uYXRpb24iLCJub25jZSI6Im4tMSIsIm5hbWUiOiJCb2IiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJib2JAY29udG9zby50ZXN0IiwidXRpIjoia3ZnMmxRUnRybFg4bF9TYnp3eVNOdyJ9.rYPMOVJRFg2r2YB_WC0twChgMmZ5R0kYSxDimC7IvMKWSIczT3zuTdQokJPdjgFuj72rsQlcz6LaixmH8ooIEA-33Bj3NpSJCsVBtkiFwMx9UAtrDJo4KAbR27oN96UbLgJfOCwUlPyYjl_JjLQ0Ia3oLLu8eIZfcjMr_K0SUtP6H24U4pE8wgL8OYq4cSuKJJyzoh9V1IuRVWpTtYVXKExITFYD5_McGOJIyHpH_D2bae5ytrxCGdoaiN2lyGuA1_vHgzNPDYmlDoujo-nQPeYyv6EnyASqTLSIFrDCQv5obfFdJPb_zw0N2rhrNlvV1mVPykcnlExlgt3cxwZlHA",
  "client_info": "eyJ1aWQiOiIyMjIyMjIyMi1iYmJiLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ1dGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIn0"
}
```

The `access_token` (`$BOB_TOKEN`), decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "22222222-bbbb-0000-0000-000000000002",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362639,
  "iat": 1796359040,
  "nbf": 1796359040,
  "oid": "22222222-bbbb-0000-0000-000000000002",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "openid profile https://management.azure.com/user_impersonation",
  "preferred_username": "bob@contoso.test",
  "uti": "LDJHFX5JIJKUuikeGdl0zQ"
}
```

The `id_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "sPiLrqZ3YOnm2Rxj72FtpRQh"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "22222222-bbbb-0000-0000-000000000002",
  "aud": "a1111111-0000-0000-0000-00000000000a",
  "exp": 1796362639,
  "iat": 1796359040,
  "nbf": 1796359040,
  "oid": "22222222-bbbb-0000-0000-000000000002",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/user_impersonation",
  "nonce": "n-1",
  "name": "Bob",
  "preferred_username": "bob@contoso.test",
  "uti": "kvg2lQRtrlX8l_SbzwySNw"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $BOB_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg",
  "name": "orders-rg",
  "type": "Microsoft.Resources/resourceGroups",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

```http
DELETE /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders-rg/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: Java-http-client/25.0.5.1
Authorization: Bearer $BOB_TOKEN
```

```http
HTTP/1.1 200 OK
```

floci-az returned `200` for the `DELETE`: it stores role assignments but evaluates none. In Azure,
Reader has `actions: */read` only, so the `GET` succeeds and the `DELETE` is refused with
`403 AuthorizationFailed`: "The client '…' with object id '22222222-bbbb-…' does not have
authorization to perform action 'Microsoft.ManagedIdentity/userAssignedIdentities/delete' over scope
'…/orders-id' or the scope is invalid" **(docs; message shape, not captured)**.

---

## 11. The tokens side by side (lab)

| Token | `oid` | `idtyp` | `scp` / `roles` | `azp` / `appid` | `aud` |
|---|---|---|---|---|---|
| Alice through `orders-web` (§3) | Alice | — | `scp: … user_impersonation` | `azp` orders-web | orders-web's client id (floci-az; Azure: ARM) |
| Alice, refreshed for Key Vault (§5) | Alice | — | `scp: … vault.azure.net/user_impersonation` | `azp` orders-web | same floci-az shortcut |
| `orders-worker`, client credentials (§6) | worker SP | `app` | none (would be `roles`) | `azp` orders-worker | `https://management.azure.com` |
| `orders-id`, managed identity (§7) | identity's `principalId` | `app` | none | `appid` = its `clientId` | `https://vault.azure.net` |
| OBO result (§8, docs) | Alice | — | `scp` for Key Vault | `azp` = the API | Key Vault |

How to tell them apart in code that receives a token: `idtyp: app` (or no `scp`) means an app acting
as itself; a `scp` claim means delegated, and `oid` is the user.

**Where floci-az differs from Azure in this run:**

| floci-az nightly | Azure |
|---|---|
| v2 user tokens have `aud` = the client id, so ARM (with validation) rejects them | `aud` = the API in the scope |
| client-credentials token `aud` = the first scope, `openid` (MSAL adds it) | `aud` = the `/.default` resource |
| an app's token `oid` = its application object id | a separate service principal object id |
| role assignments stored, never evaluated | evaluated on every call |
| no consent, no `roles` claim | consent and app role assignments |
| OBO not implemented | supported for confidential clients |
| Key Vault accepts any token | checks `aud`, signature and data-plane roles |
| ID token carries `scp` | ID tokens have no `scp` |

## 12. A service principal's lifecycle, step by step (lab)

The seven steps of the slide in [azure.md, "The two lifecycles"](azure.md#the-two-lifecycles), run
against this floci-az build, then the managed identity's three. The example is the one used there:
`orders-api` reads blobs from the storage account `ordersdata`. Same container, seed file and
proxy as above (token validation on, so ARM needs a token for ARM). Requests sent by a Python
script, shown in the same format as the rest of this file.

**The admin.** Alice gets two tokens with the password grant on the v1 endpoint, so each one's
`aud` is the resource (`resource=`): one for ARM, one for Graph. The later requests call them
`$ALICE_ARM` and `$ALICE_GRAPH`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=password
&client_id=a1111111-0000-0000-0000-00000000000a
&username=alice@contoso.test
&password=alice-dev-only-Pa55
&resource=https://management.azure.com/
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi8iLCJzdWIiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tLyIsImV4cCI6MTc5NjM2Mjc0NiwiaWF0IjoxNzk2MzU5MTQ3LCJuYmYiOjE3OTYzNTkxNDcsIm9pZCI6IjExMTExMTExLWFhYWEtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMSIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjEuMCIsImFwcGlkIjoiYTExMTExMTEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDBhIiwic2NwIjoiaHR0cHM6Ly9tYW5hZ2VtZW50LmF6dXJlLmNvbS8iLCJ1cG4iOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1bmlxdWVfbmFtZSI6ImFsaWNlQGNvbnRvc28udGVzdCIsInV0aSI6InBLcWZYUGFkUS1MMmxNX2M5Nk5mSGcifQ.BdvbPzZAgvEfClww5YMAt1euDv7ecEw1-idjxqWhG_liMia7Ac69sTi3FRYL8-Atryode0uQB22Sv_CMoHWfFXcL5yQuEd6TxkdnuNSHwdNJRGA7Ipmj1QLqfS1Ph1seglSzCiZsWppWkuc58Ve8MuCrliIRk88FcDuV5x41cOhoqdc83vQtU0byymQhu_vh8Vzbv2uxEAW-Ob1kcQjT0vRs5sOtpyAFlFDIq9g0qqd5QCe2M3L4cM7Ez4i2k9FF1F-ggTSeBvtxyvJ0xqJUxb-rgsaUbFXLdsNz-C9pCJttNJf_9RmX7aq5npK2ZnoAjk6n4wFZsCjRk0yQvl2Snw"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "https://management.azure.com/",
  "exp": 1796362746,
  "iat": 1796359147,
  "nbf": 1796359147,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://management.azure.com/",
  "upn": "alice@contoso.test",
  "unique_name": "alice@contoso.test",
  "uti": "pKqfXPadQ-L2lM_c96NfHg"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=password
&client_id=a1111111-0000-0000-0000-00000000000a
&username=alice@contoso.test
&password=alice-dev-only-Pa55
&resource=https://graph.microsoft.com/
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://graph.microsoft.com/",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi8iLCJzdWIiOiIxMTExMTExMS1hYWFhLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJhdWQiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20vIiwiZXhwIjoxNzk2MzYyNzQ3LCJpYXQiOjE3OTYzNTkxNDgsIm5iZiI6MTc5NjM1OTE0OCwib2lkIjoiMTExMTExMTEtYWFhYS0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMS4wIiwiYXBwaWQiOiJhMTExMTExMS0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMGEiLCJzY3AiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20vIiwidXBuIjoiYWxpY2VAY29udG9zby50ZXN0IiwidW5pcXVlX25hbWUiOiJhbGljZUBjb250b3NvLnRlc3QiLCJ1dGkiOiJwUkF3UE0xdDA4VWcxemd0VE9lYmVRIn0.n75qgJrDss2aG9vP_ThTlpYjQFb__CYJzj5jLOvVMm_FcuBmVYnmMAXDuC5yxk1J1J7rteTIHFZnCERNvr-yd5IBMe5Zbo3vuidy1DdpQ5N5Z1FZ5ZTLZEFT-dSAv-w4vqeIn6UXY_dmRl3LOH-HGIWXEhvtfPvxOnp56zHGjMps8TorysXBthm6YXk032TGXxg_t3mC-UrOMK6Co7y3QI-k3hzZN5wmXkibSDqdjTVEGNbnEMEGUsUH9LFx-YsDHT1bDhuswd9IVvCfC4vvoizEO5t76J9ytzcVgEP8ikzcHTJB_gz_Re0GgWgscJqEiHPxDbaoD_thBRaGEyBlQg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "11111111-aaaa-0000-0000-000000000001",
  "aud": "https://graph.microsoft.com/",
  "exp": 1796362747,
  "iat": 1796359148,
  "nbf": 1796359148,
  "oid": "11111111-aaaa-0000-0000-000000000001",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "a1111111-0000-0000-0000-00000000000a",
  "scp": "https://graph.microsoft.com/",
  "upn": "alice@contoso.test",
  "unique_name": "alice@contoso.test",
  "uti": "pRAwPM1t08Ug1zgtTOebeQ"
}
```

The resource group and the storage account the app will read from:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders",
  "name": "orders",
  "type": "Microsoft.Resources/resourceGroups",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata?api-version=2023-05-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "location": "westeurope",
  "kind": "StorageV2",
  "sku": {
    "name": "Standard_LRS"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
  "name": "ordersdata",
  "type": "Microsoft.Storage/storageAccounts",
  "location": "westeurope",
  "sku": {
    "name": "Standard_LRS",
    "tier": "Standard"
  },
  "kind": "StorageV2",
  "properties": {
    "supportsHttpsTrafficOnly": false,
    "accessTier": "Hot",
    "encryption": {
      "services": {
        "blob": {
          "enabled": true,
          "keyType": "Account"
        },
        "file": {
          "enabled": true,
          "keyType": "Account"
        },
        "queue": {
          "enabled": true,
          "keyType": "Account"
        },
        "table": {
          "enabled": true,
          "keyType": "Account"
        }
      },
      "keySource": "Microsoft.Storage"
    },
    "provisioningState": "Succeeded",
    "isHnsEnabled": false,
    "primaryEndpoints": {
      "table": "http://ordersdata.table.core.windows.net/",
      "dfs": "http://ordersdata.dfs.core.windows.net/",
      "queue": "http://ordersdata.queue.core.windows.net/",
      "blob": "http://ordersdata.blob.core.windows.net/"
    },
    "primaryLocation": "westeurope",
    "statusOfPrimary": "available"
  }
}
```

### Step 1. Create service principal

Creating the application object. Graph returns its object `id` and the generated `appId`:

```http
POST /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "displayName": "orders-api",
  "signInAudience": "AzureADMyOrg"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "27124fca-afb8-4dd8-bfe0-75a81e8861ca",
  "deletedDateTime": null,
  "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "displayName": "orders-api",
  "createdDateTime": null,
  "signInAudience": "AzureADMyOrg",
  "identifierUris": [],
  "api": {
    "acceptMappedClaims": null,
    "knownClientApplications": [],
    "requestedAccessTokenVersion": null,
    "oauth2PermissionScopes": [],
    "preAuthorizedApplications": []
  },
  "web": {
    "homePageUrl": null,
    "logoutUrl": null,
    "redirectUris": [],
    "implicitGrantSettings": {
      "enableAccessTokenIssuance": false,
      "enableIdTokenIssuance": false
    }
  },
  "spa": {
    "redirectUris": []
  },
  "publicClient": {
    "redirectUris": []
  },
  "requiredResourceAccess": [],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": []
}
```

floci-az created the service principal with it, as the portal and `az ad sp create-for-rbac` do. A
lookup by `appId` finds it, with its own object id (`a7de6e95-…`):

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%27d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0%27 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
      "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0"
    }
  ]
}
```

Creating it explicitly, the second Graph call Azure needs, isn't implemented in this build:

```http
POST /v1.0/servicePrincipals HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0"
}
```

```http
HTTP/1.1 405 Method Not Allowed
```

The identity exists but has no credential, so it can't get a token:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json

{
  "error": "invalid_client",
  "error_description": "AADSTS7000218: The request body must contain the following parameter: 'client_assertion' or 'client_secret'.\r\nTrace ID: c6652f05-81ed-414b-89c5-e8cb97d6b494\r\nCorrelation ID: 4709b8d4-30d1-4ccf-8d8a-9abccc76c0e7\r\nTimestamp: 2026-12-04 04:39:36Z",
  "error_codes": [
    7000218
  ],
  "timestamp": "2026-12-04 04:39:36Z",
  "trace_id": "c6652f05-81ed-414b-89c5-e8cb97d6b494",
  "correlation_id": "4709b8d4-30d1-4ccf-8d8a-9abccc76c0e7",
  "error_uri": "https://login.microsoftonline.com/error?code=7000218"
}
```

### Step 2. Grant permissions

The role's id, looked up by name, then the assignment on the storage account to the **service
principal's object id**:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions?api-version=2022-04-01&$filter=roleName%20eq%20%27Storage%20Blob%20Data%20Reader%27 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
      "type": "Microsoft.Authorization/roleDefinitions",
      "name": "2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
      "properties": {
        "roleName": "Storage Blob Data Reader",
        "type": "BuiltInRole",
        "description": "Allows for read access to Azure Storage blob containers and data",
        "assignableScopes": [
          "/"
        ],
        "permissions": [
          {
            "actions": [
              "Microsoft.Storage/storageAccounts/blobServices/containers/read",
              "Microsoft.Storage/storageAccounts/blobServices/generateUserDelegationKey/action"
            ],
            "notActions": [],
            "dataActions": [
              "Microsoft.Storage/storageAccounts/blobServices/containers/blobs/read"
            ],
            "notDataActions": []
          }
        ],
        "createdOn": null,
        "updatedOn": null,
        "createdBy": null,
        "updatedBy": null
      }
    }
  ]
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/eeef11e4-3fcb-4d52-9e98-92e8f1b8042b?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
    "principalType": "ServicePrincipal"
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
    "principalType": "ServicePrincipal",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:39:37.010844092Z",
    "updatedOn": "2026-12-04T04:39:37.010844092Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

`createdBy` is Alice's `oid`, from `$ALICE_ARM`. The same principal, role and scope under a second
assignment name is refused, as in Azure:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/09503ca4-a52a-4a7b-a458-85b515706267?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
    "principalType": "ServicePrincipal"
  }
}
```

```http
HTTP/1.1 409 Conflict
Content-Type: application/json

{
  "error": {
    "message": "The role assignment already exists.",
    "code": "RoleAssignmentExists"
  }
}
```

### Step 3. Set credentials

A client secret, added to the **application object**. `secretText` is in this response only:

```http
POST /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca/addPassword HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "passwordCredential": {
    "displayName": "prod-2026-12"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "customKeyIdentifier": null,
  "displayName": "prod-2026-12",
  "endDateTime": "2028-12-03T04:39:37.036839467Z",
  "hint": "oUZ",
  "keyId": "3a619257-6956-47ad-a126-313a0d4a6b74",
  "secretText": "oUZLQFKgWtSORPnpu0NW53kcGdJZNYxit8oCzLmv",
  "startDateTime": "2026-12-04T04:39:37.036839467Z",
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#microsoft.graph.passwordCredential"
}
```

Reading the application back shows the credential's `keyId`, `displayName`, `hint` (the first
three characters) and dates, and `secretText: null`:

```http
GET /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "27124fca-afb8-4dd8-bfe0-75a81e8861ca",
  "deletedDateTime": null,
  "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "displayName": "orders-api",
  "createdDateTime": "2026-12-04T04:39:36.934541384Z",
  "signInAudience": "AzureADMyOrg",
  "identifierUris": [],
  "api": {
    "acceptMappedClaims": null,
    "knownClientApplications": [],
    "requestedAccessTokenVersion": null,
    "oauth2PermissionScopes": [],
    "preAuthorizedApplications": []
  },
  "web": {
    "homePageUrl": null,
    "logoutUrl": null,
    "redirectUris": [],
    "implicitGrantSettings": {
      "enableAccessTokenIssuance": false,
      "enableIdTokenIssuance": false
    }
  },
  "spa": {
    "redirectUris": []
  },
  "publicClient": {
    "redirectUris": []
  },
  "requiredResourceAccess": [],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": [
    {
      "customKeyIdentifier": null,
      "displayName": "prod-2026-12",
      "endDateTime": "2028-12-03T04:39:37.036839467Z",
      "hint": "oUZ",
      "keyId": "3a619257-6956-47ad-a126-313a0d4a6b74",
      "secretText": null,
      "startDateTime": "2026-12-04T04:39:37.036839467Z"
    }
  ]
}
```

A federated credential (the option that needs no secret at all) isn't implemented on applications
in this build:

```http
POST /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca/federatedIdentityCredentials HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "name": "github-main",
  "issuer": "https://token.actions.githubusercontent.com",
  "subject": "repo:example/orders-api:ref:refs/heads/main",
  "audiences": [
    "api://AzureADTokenExchange"
  ]
}
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": {
    "code": "Request_BadRequest",
    "message": "Unsupported action 'federatedIdentityCredentials' on applications.",
    "innerError": {
      "date": "2026-12-04T04:39:38.101634176Z",
      "client-request-id": "aee99351-5b36-46c3-811e-bb8eaa16bb4d",
      "request-id": "fabccede-0538-405a-b421-1d332f047236"
    }
  }
}
```

### Step 4. Store credentials on the resource

What runs on the server is the three variables of `EnvironmentCredential`:

```text
AZURE_TENANT_ID=00000000-0000-0000-0000-000000000002
AZURE_CLIENT_ID=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
AZURE_CLIENT_SECRET=oUZLQFKgWtSORPnpu0NW53kcGdJZNYxit8oCzLmv      # secretText from step 3
```

and what the SDK sends with them, a client credentials request. The token's `oid` is the service
principal (`a7de6e95-…`), and `aud` is Storage:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=oUZLQFKgWtSORPnpu0NW53kcGdJZNYxit8oCzLmv
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYTdkZTZlOTUtN2Y3ZC0zZWE3LTg2NzItMTkwZjRiZTlkNGJjIiwiYXVkIjoiaHR0cHM6Ly9zdG9yYWdlLmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2Mjc3OCwiaWF0IjoxNzk2MzU5MTc5LCJuYmYiOjE3OTYzNTkxNzksIm9pZCI6ImE3ZGU2ZTk1LTdmN2QtM2VhNy04NjcyLTE5MGY0YmU5ZDRiYyIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImQ3MGQzZDRjLWIyYTktNDcwZi1iZDNkLTBkODUyZWQ1YWJlMCIsImlkdHlwIjoiYXBwIiwidXRpIjoiZS1WYzRTdU01UXBxcFk5Tm5Da3lNUSJ9.sd6aIOj7aAcUTXj9FhApn8rK9GK_E0crzLh050MUL5FQVkeJcOOZdTbIRqJbZhvEhb_iXNdaP_2gvTd56KzZ66h_mfKnDZNl63tIk-tRziwdhjigkbAqbcureeWUGpl4SfTHj_79_CSHI02fhE2xu2F4kaqRZZpvdo4RvUWuInfxLlSoaQ98GY-3nYeJ0m0svlCkHutVQiVreBwzH4So1EQ6-RTmfWwp2pt_1lx8Yc9HJJR7JL7ebf6pix0hyRpyXidTsc5fEx0NwL6eK3V8yXJRwqvJvAs5Ul5PTw74fpN927fkXOtmOdihrPsADJtdbBIYMxnEETn0Q9Bc82TMGg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "aud": "https://storage.azure.com",
  "exp": 1796362778,
  "iat": 1796359179,
  "nbf": 1796359179,
  "oid": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "idtyp": "app",
  "uti": "e-Vc4SuM5QpqpY9NnCkyMQ"
}
```

Unlike the seeded apps (§1), whose tokens carry the application object id, an application created
through Graph gets tokens with its service principal's id, as in Azure.

### Step 5. Rotate credentials

A second secret is added first. Both are valid at the same time, which is what lets every copy be
updated before the old one goes:

```http
POST /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca/addPassword HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "passwordCredential": {
    "displayName": "prod-2027-06"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "customKeyIdentifier": null,
  "displayName": "prod-2027-06",
  "endDateTime": "2028-12-03T04:39:39.157424385Z",
  "hint": "Knf",
  "keyId": "b4eb8985-0fcc-404a-861e-bd9f1f619720",
  "secretText": "KnfetwKViBQ_knbDlsDA9tXZmxCobc1qlZKIar.I",
  "startDateTime": "2026-12-04T04:39:39.157424385Z",
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#microsoft.graph.passwordCredential"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=oUZLQFKgWtSORPnpu0NW53kcGdJZNYxit8oCzLmv
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYTdkZTZlOTUtN2Y3ZC0zZWE3LTg2NzItMTkwZjRiZTlkNGJjIiwiYXVkIjoiaHR0cHM6Ly9zdG9yYWdlLmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2Mjc4MCwiaWF0IjoxNzk2MzU5MTgxLCJuYmYiOjE3OTYzNTkxODEsIm9pZCI6ImE3ZGU2ZTk1LTdmN2QtM2VhNy04NjcyLTE5MGY0YmU5ZDRiYyIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImQ3MGQzZDRjLWIyYTktNDcwZi1iZDNkLTBkODUyZWQ1YWJlMCIsImlkdHlwIjoiYXBwIiwidXRpIjoiTVBKUk5tOENXZDR5c1lPVnl2RHY0QSJ9.2X2BGna5BWCCQ9SFAiDEm_TfuEid8DKmuH1-68-RrkK2Bm35P9UAqHyfv-fOBfxovhHgDzZIFEAZhC9ltD9sJ8wQJNy1BhIeA5DH5yNTEt3UbfKWVlvfF_pkAV8_AGuagqAQItnatnqyj_NExoy7yuBW6cW6dJ6Qu0zIMLXzgwLrLmrWGTUtDF-vUoKhksNolwS-khQ-1skgMbQGLJeAJ6TTied5C7mCk53C2RZ_f1-N8jJgUWjlO-pip5XfIZtJIA0-P_w5dUC8KmppDyftlIksmPBn6dV-58CtdyxhDq8hs9ugRHFsywjn2FrkcF0CyGMN_hvZvV8dyxa_NLqNDw"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "aud": "https://storage.azure.com",
  "exp": 1796362780,
  "iat": 1796359181,
  "nbf": 1796359181,
  "oid": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "idtyp": "app",
  "uti": "MPJRNm8CWd4ysYOVyvDv4A"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=KnfetwKViBQ_knbDlsDA9tXZmxCobc1qlZKIar.I
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYTdkZTZlOTUtN2Y3ZC0zZWE3LTg2NzItMTkwZjRiZTlkNGJjIiwiYXVkIjoiaHR0cHM6Ly9zdG9yYWdlLmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2Mjc4MiwiaWF0IjoxNzk2MzU5MTgzLCJuYmYiOjE3OTYzNTkxODMsIm9pZCI6ImE3ZGU2ZTk1LTdmN2QtM2VhNy04NjcyLTE5MGY0YmU5ZDRiYyIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImQ3MGQzZDRjLWIyYTktNDcwZi1iZDNkLTBkODUyZWQ1YWJlMCIsImlkdHlwIjoiYXBwIiwidXRpIjoiVWxqMFBFVmpMam1NWE1fNEJfaEU1dyJ9.U6ZrQ9yZ_HKxgd4SHwkU9RRVyEIIamlNGaUl_m7iyZRqI0gUjJj6EBiX6ZvF8EcVeVMeZia3WlB7MHT5EglpvZ9KuwjXITtSLZwhnZoe0o6O2fgfH_MJMgFJ-qjs32xx_t9G9RPi6eHOQqMDWcYMC3FOur4VT0FqxOvlQ0q331MqGQQJmvAUt3M2vdn058tWu45M-zASEXrfB1rq4Q2zd5phoI3UOYxVjZbk8J368KRKabxBIegGVCqMwV1KSQ6HbfLiNj2G6bERoTk0rXrhrm-GkL4Tn0ua-fwBRcTmLwF_mGsTpPzIXubn26AisOk63f7BOIyZkfa34i3M5f3CIQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "aud": "https://storage.azure.com",
  "exp": 1796362782,
  "iat": 1796359183,
  "nbf": 1796359183,
  "oid": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "idtyp": "app",
  "uti": "Ulj0PEVjLjmMXM_4B_hE5w"
}
```

### Step 6. Clean up credentials

The application lists both credentials, told apart by `keyId` and `displayName`:

```http
GET /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "27124fca-afb8-4dd8-bfe0-75a81e8861ca",
  "deletedDateTime": null,
  "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "displayName": "orders-api",
  "createdDateTime": "2026-12-04T04:39:36.934541384Z",
  "signInAudience": "AzureADMyOrg",
  "identifierUris": [],
  "api": {
    "acceptMappedClaims": null,
    "knownClientApplications": [],
    "requestedAccessTokenVersion": null,
    "oauth2PermissionScopes": [],
    "preAuthorizedApplications": []
  },
  "web": {
    "homePageUrl": null,
    "logoutUrl": null,
    "redirectUris": [],
    "implicitGrantSettings": {
      "enableAccessTokenIssuance": false,
      "enableIdTokenIssuance": false
    }
  },
  "spa": {
    "redirectUris": []
  },
  "publicClient": {
    "redirectUris": []
  },
  "requiredResourceAccess": [],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": [
    {
      "customKeyIdentifier": null,
      "displayName": "prod-2026-12",
      "endDateTime": "2028-12-03T04:39:37.036839467Z",
      "hint": "oUZ",
      "keyId": "3a619257-6956-47ad-a126-313a0d4a6b74",
      "secretText": null,
      "startDateTime": "2026-12-04T04:39:37.036839467Z"
    },
    {
      "customKeyIdentifier": null,
      "displayName": "prod-2027-06",
      "endDateTime": "2028-12-03T04:39:39.157424385Z",
      "hint": "Knf",
      "keyId": "b4eb8985-0fcc-404a-861e-bd9f1f619720",
      "secretText": null,
      "startDateTime": "2026-12-04T04:39:39.157424385Z"
    }
  ]
}
```

Removing the old one by `keyId`:

```http
POST /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca/removePassword HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
Content-Type: application/json

{
  "keyId": "3a619257-6956-47ad-a126-313a0d4a6b74"
}
```

```http
HTTP/1.1 204 No Content
```

From then on the old secret is refused, wherever a copy of it is left, and the new one still works:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=oUZLQFKgWtSORPnpu0NW53kcGdJZNYxit8oCzLmv
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json

{
  "error": "invalid_client",
  "error_description": "AADSTS7000215: Invalid client secret provided. Ensure the secret being sent in the request is the client secret value, not the client secret ID, for a secret added to app 'd70d3d4c-b2a9-470f-bd3d-0d852ed5abe0'.\r\nTrace ID: fac487f6-c1c3-48b4-ab10-f82fbea814ae\r\nCorrelation ID: f467d806-394b-4163-80b1-d447571b66ba\r\nTimestamp: 2026-12-04 04:39:44Z",
  "error_codes": [
    7000215
  ],
  "timestamp": "2026-12-04 04:39:44Z",
  "trace_id": "fac487f6-c1c3-48b4-ab10-f82fbea814ae",
  "correlation_id": "f467d806-394b-4163-80b1-d447571b66ba",
  "error_uri": "https://login.microsoftonline.com/error?code=7000215"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=KnfetwKViBQ_knbDlsDA9tXZmxCobc1qlZKIar.I
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi92Mi4wIiwic3ViIjoiYTdkZTZlOTUtN2Y3ZC0zZWE3LTg2NzItMTkwZjRiZTlkNGJjIiwiYXVkIjoiaHR0cHM6Ly9zdG9yYWdlLmF6dXJlLmNvbSIsImV4cCI6MTc5NjM2Mjc4NCwiaWF0IjoxNzk2MzU5MTg1LCJuYmYiOjE3OTYzNTkxODUsIm9pZCI6ImE3ZGU2ZTk1LTdmN2QtM2VhNy04NjcyLTE5MGY0YmU5ZDRiYyIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6ImQ3MGQzZDRjLWIyYTktNDcwZi1iZDNkLTBkODUyZWQ1YWJlMCIsImlkdHlwIjoiYXBwIiwidXRpIjoiaWd3U1pFRUhoR2dmTXVVYUd1U2NQUSJ9.EImuuflI9YKdw8gka9vcpkE0cRBubSgAWPr5xXTDs4pvsHsfSxhnyOVMbDuPvo01a55L312fLJ0IgiGWKWwdyuPXjXs7iWtrthe_j8GoCvLyqaEkP6HRVkPqTO3rfTmxRzC7eOpPBSXg_l1Tyqs7522IVJJ4g4V9KErwT05EoGaAsXilTTWcev5ZmXsdyRzaoCqfmDoWfms1Lp1I1-F9V3sRU1MIIDm84tHh-Qzdh0pS5ItwxQjbgGeeJBZbntFwR89TBPf3aZ0PZysK0lK8hnfcglVRXyCRjD86YQxGMejcqH1v1VifTGxrZ0tboQ4N4pfgCBOSETA1l4cAsMZjyA"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "aud": "https://storage.azure.com",
  "exp": 1796362784,
  "iat": 1796359185,
  "nbf": 1796359185,
  "oid": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0",
  "idtyp": "app",
  "uti": "igwSZEEHhGgfMuUaGuScPQ"
}
```

### Step 7. Delete service principal

Deleting the application:

```http
DELETE /v1.0/applications/27124fca-afb8-4dd8-bfe0-75a81e8861ca HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 204 No Content
```

The service principal went with it. The lookup now returns floci-az's placeholder `…0010`, the
same one it returns for any unknown `appId`
([azure-local-lab.md §5](azure-local-lab.md#5-managed-identity)):

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%27d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0%27 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "00000000-0000-0000-0000-000000000010",
      "appId": "d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0"
    }
  ]
}
```

Azure keeps deleted applications for 30 days, under `directory/deletedItems`. floci-az doesn't
have that endpoint:

```http
GET /v1.0/directory/deletedItems/microsoft.graph.application HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_GRAPH
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/directory/deletedItems/microsoft.graph.application"
  }
}
```

The secret that was still valid stops working:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=d70d3d4c-b2a9-470f-bd3d-0d852ed5abe0
&client_secret=KnfetwKViBQ_knbDlsDA9tXZmxCobc1qlZKIar.I
&scope=https://storage.azure.com/.default
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "unauthorized_client",
  "error_description": "AADSTS700016: Application with identifier 'd70d3d4c-b2a9-470f-bd3d-0d852ed5abe0' was not found in the directory '00000000-0000-0000-0000-000000000002'. This can happen if the application has not been installed by the administrator of the tenant or consented to by any user in the tenant. You may have sent your authentication request to the wrong tenant.\r\nTrace ID: 1768ac97-4a9d-44a5-a929-6787facf2918\r\nCorrelation ID: dadb492d-c045-4c33-aefa-79a7235c0db8\r\nTimestamp: 2026-12-04 04:39:45Z",
  "error_codes": [
    700016
  ],
  "timestamp": "2026-12-04 04:39:45Z",
  "trace_id": "1768ac97-4a9d-44a5-a929-6787facf2918",
  "correlation_id": "dadb492d-c045-4c33-aefa-79a7235c0db8",
  "error_uri": "https://login.microsoftonline.com/error?code=700016"
}
```

**The role assignment is left behind.** It still names the deleted service principal's object id:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleAssignments?api-version=2022-04-01&$filter=principalId%20eq%20%27a7de6e95-7f7d-3ea7-8672-190f4be9d4bc%27 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
      "type": "Microsoft.Authorization/roleAssignments",
      "name": "eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
      "properties": {
        "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
        "principalId": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
        "principalType": "ServicePrincipal",
        "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
        "condition": null,
        "conditionVersion": null,
        "createdOn": "2026-12-04T04:39:37.010844092Z",
        "updatedOn": "2026-12-04T04:39:37.010844092Z",
        "createdBy": "11111111-aaaa-0000-0000-000000000001",
        "updatedBy": "11111111-aaaa-0000-0000-000000000001",
        "delegatedManagedIdentityResourceId": null,
        "description": null
      }
    }
  ]
}
```

It has to be deleted on its own:

```http
DELETE /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/eeef11e4-3fcb-4d52-9e98-92e8f1b8042b?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "eeef11e4-3fcb-4d52-9e98-92e8f1b8042b",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "a7de6e95-7f7d-3ea7-8672-190f4be9d4bc",
    "principalType": "ServicePrincipal",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:39:37.010844092Z",
    "updatedOn": "2026-12-04T04:39:37.010844092Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

### The managed identity's three steps

**Create the resource with a managed identity.** Here a user-assigned identity, which is a
resource of its own. Azure creates its service principal; there's no application object and no
secret:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-api-id?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-api-id",
  "name": "orders-api-id",
  "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
  "location": "westeurope",
  "tags": {},
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "principalId": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
    "clientId": "7618d140-7a6f-4a08-9e5b-ced601929d1a"
  }
}
```

**Grant permissions**, the same way, to its `principalId`:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/2a11ad70-e398-4971-9d5b-7759c923c823?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
    "principalType": "ServicePrincipal"
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/2a11ad70-e398-4971-9d5b-7759c923c823",
  "type": "Microsoft.Authorization/roleAssignments",
  "name": "2a11ad70-e398-4971-9d5b-7759c923c823",
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
    "principalId": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
    "principalType": "ServicePrincipal",
    "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
    "condition": null,
    "conditionVersion": null,
    "createdOn": "2026-12-04T04:39:45.512774138Z",
    "updatedOn": "2026-12-04T04:39:45.512774138Z",
    "createdBy": "11111111-aaaa-0000-0000-000000000001",
    "updatedBy": "11111111-aaaa-0000-0000-000000000001",
    "delegatedManagedIdentityResourceId": null,
    "description": null
  }
}
```

**The role assignment has three parts:**

| Part | Value | In this run |
|---|---|---|
| who | the identity's **`principalId`** (not its `clientId`) | `b51ec182-b19f-4a54-8b1d-3a2b58e191c8` |
| what | a role, here **Storage Blob Data Reader** | `roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1` |
| where | the scope, here **the storage account** | `…/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata` |

The same assignment with the Azure CLI **(docs)**:

```text
az role assignment create --assignee-object-id <principalId> \
  --assignee-principal-type ServicePrincipal \
  --role "Storage Blob Data Reader" --scope <storage account resource id>
```

Pick a **data** role (Storage Blob Data Reader, or Storage Blob Data Contributor to write) to read
or write blobs. Reader and Contributor only manage the account itself; they give no access to blob
contents.

**The identity isn't attached to anything yet.** That's expected for a user-assigned identity.
There are two kinds **(docs)**:

- **System-assigned:** switched on for one resource (`"identity": {"type": "SystemAssigned"}` on a
  VM, for example). It belongs to that resource and is deleted with it, so it's attached from the
  start.
- **User-assigned:** a resource of its own (`Microsoft.ManagedIdentity/userAssignedIdentities`),
  like `orders-api-id` here. It's created on its own, attached to nothing, and then attached to one
  or more resources.

Attaching it is a change to the **compute resource**, not to the identity. For a VM, the VM's
`identity` block names the identity's resource id:

```json
"identity": {
  "type": "UserAssigned",
  "userAssignedIdentities": {
    "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-api-id": {}
  }
}
```

App Service, Functions and Container Apps take the same block. An AKS Pod doesn't attach it this
way: it uses a federated credential on the identity (Workload Identity,
[azure-local-lab.md §5](azure-local-lab.md#5-managed-identity)).

So the full order for a user-assigned identity is: create it, assign the role, attach it to the
resource, and then code on that resource asks IMDS for a token with the identity's `clientId`.

**This run skipped the attach step, and IMDS still returned a token.** floci-az doesn't check
attachment. In Azure, IMDS on a VM only issues tokens for identities attached to that VM
**(docs)**.

The code gets a token from IMDS, with no secret. `oid` is the `principalId`, `appid` the
`clientId`:

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01&resource=https%3A%2F%2Fstorage.azure.com%2F&client_id=7618d140-7a6f-4a08-9e5b-ced601929d1a HTTP/1.1
Host: 127.0.0.1:4578
Metadata: true
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjRGSENiSUZ2UkVNTFRQMF9IbkVoeHpLSCJ9.eyJpc3MiOiJodHRwczovLzEyNy4wLjAuMTo0NTc4LzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMi8iLCJzdWIiOiJiNTFlYzE4Mi1iMTlmLTRhNTQtOGIxZC0zYTJiNThlMTkxYzgiLCJhdWQiOiJodHRwczovL3N0b3JhZ2UuYXp1cmUuY29tLyIsImV4cCI6MTc5NjM2Mjc4NCwiaWF0IjoxNzk2MzU5MTg1LCJuYmYiOjE3OTYzNTkxODUsIm9pZCI6ImI1MWVjMTgyLWIxOWYtNGE1NC04YjFkLTNhMmI1OGUxOTFjOCIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjEuMCIsImFwcGlkIjoiNzYxOGQxNDAtN2E2Zi00YTA4LTllNWItY2VkNjAxOTI5ZDFhIiwiaWR0eXAiOiJhcHAiLCJ4bXNfbWlyaWQiOiIvc3Vic2NyaXB0aW9ucy8wMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEvcmVzb3VyY2VHcm91cHMvb3JkZXJzL3Byb3ZpZGVycy9NaWNyb3NvZnQuTWFuYWdlZElkZW50aXR5L3VzZXJBc3NpZ25lZElkZW50aXRpZXMvb3JkZXJzLWFwaS1pZCIsInV0aSI6ImYxREhTbm16dFVDQXgwbWpDS09IY3cifQ.KlzRm0UwJjPi4i_WLdvp1pomPYkPIqc0yQkoiMm6XRpLKycVIDx88aKLzFBEBLbTuxB2J99nbqIjCkNANM86YYEXYHfo1SaMazukLVd_DRbYhcpIYxfS4_WnP6-WpqANmhMFKzYMHe_MjEEf4IBcKH_LqbSnzLf5jyr59xdf175rmFaZRTDVoJxIuFUWmGwcVOK-AVSjpcRGkhkMnyPqPHfuTi0UpBajSpF6I_vjv8Gc4SQUNIsQkntgknfhWwSWnjTCxnQOk5OQyt1pMF_mxRY32UsAQxbTmcrsq2464l5ZpiC7LWEACnZWWCAoL-EPOIMae7cmKVrtVTTUWFXUvQ",
  "client_id": "7618d140-7a6f-4a08-9e5b-ced601929d1a",
  "expires_in": "3599",
  "expires_on": "1796362784",
  "ext_expires_in": "3599",
  "not_before": "1796359185",
  "resource": "https://storage.azure.com/",
  "token_type": "Bearer"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "4FHCbIFvREMLTP0_HnEhxzKH"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
  "aud": "https://storage.azure.com/",
  "exp": 1796362784,
  "iat": 1796359185,
  "nbf": 1796359185,
  "oid": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "7618d140-7a6f-4a08-9e5b-ced601929d1a",
  "idtyp": "app",
  "xms_mirid": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-api-id",
  "uti": "f1DHSnmztUCAx0mjCKOHcw"
}
```

**Delete the resource:**

```http
DELETE /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-api-id?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
```

```http
HTTP/1.1 200 OK
```

The identity is gone, but **its role assignment stays**, just like the service principal's in
step 7:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleAssignments?api-version=2022-04-01&$filter=principalId%20eq%20%27b51ec182-b19f-4a54-8b1d-3a2b58e191c8%27 HTTP/1.1
Host: 127.0.0.1:4578
Authorization: Bearer $ALICE_ARM
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata/providers/Microsoft.Authorization/roleAssignments/2a11ad70-e398-4971-9d5b-7759c923c823",
      "type": "Microsoft.Authorization/roleAssignments",
      "name": "2a11ad70-e398-4971-9d5b-7759c923c823",
      "properties": {
        "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/2a2b9908-6ea1-4ae2-8e65-a410df84e7d1",
        "principalId": "b51ec182-b19f-4a54-8b1d-3a2b58e191c8",
        "principalType": "ServicePrincipal",
        "scope": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/orders/providers/Microsoft.Storage/storageAccounts/ordersdata",
        "condition": null,
        "conditionVersion": null,
        "createdOn": "2026-12-04T04:39:45.512774138Z",
        "updatedOn": "2026-12-04T04:39:45.512774138Z",
        "createdBy": "11111111-aaaa-0000-0000-000000000001",
        "updatedBy": "11111111-aaaa-0000-0000-000000000001",
        "delegatedManagedIdentityResourceId": null,
        "description": null
      }
    }
  ]
}
```

| Step | Service principal (this run) | Managed identity (this run) |
|---|---|---|
| 1. Create | `POST /applications`; the service principal came with it | `PUT …/userAssignedIdentities/orders-api-id` |
| 2. Grant | role assignment to the SP's object id; a duplicate got `409` | role assignment to `principalId` |
| 3. Set credentials | `addPassword`; `secretText` returned once | none |
| 4. Store | three environment variables, sent as `client_secret=` | none: IMDS with `Metadata: true` |
| 5. Rotate | second `addPassword`; both secrets valid | none |
| 6. Clean up | `removePassword`; the old secret then failed with `AADSTS7000215` | none |
| 7. Delete | `DELETE /applications/{id}`; tokens then failed with `AADSTS700016` | `DELETE` of the identity |
| left over | the role assignment | the role assignment |

Where floci-az differs here: Azure needs the second call (`POST /servicePrincipals`) when the
application is created through Graph, keeps the deleted application in `deletedItems`, and supports
federated credentials on applications. Role assignments stay behind after a delete in Azure too
**(docs)**.


## Related notes

- [azure.md §4](azure.md#4-identity): users, service principals, managed identities, the three permission systems
- [azure-local-lab.md](azure-local-lab.md): floci-az 0.16.0 service by service
- [workload-identity.md](workload-identity.md): Workload Identity, federated tokens, and the Java SDK's client assertion
- [oauth-client-authentication.md](oauth-client-authentication.md): client secrets, certificates and assertions in OAuth
