# Azure locally with floci-az (lab)

Entra ID, Graph, ARM, virtual networks, virtual machines, managed identity, Key Vault, AKS, Container
Apps and ARM templates, each tried against [floci-az](https://github.com/floci-io/floci-az), a local
Azure emulator. Every request below was sent and every response is the one that came back, in full:
tokens, secrets, ids and keys included. They are local, throwaway values.

How the code behind it works (token minting, validation, IMDS) is in
[azure.md §4, Entra ID locally](azure.md#entra-id-locally-floci-az-from-the-source-not-run).

- [Setup](#setup)
- [1. Entra ID](#1-entra-id)
- [2. Microsoft Graph](#2-microsoft-graph)
- [3. Resource groups and virtual networks](#3-resource-groups-and-virtual-networks)
- [4. Virtual machines](#4-virtual-machines)
- [5. Managed identity](#5-managed-identity)
- [6. Key Vault](#6-key-vault)
- [7. AKS](#7-aks)
- [8. Container Apps](#8-container-apps)
- [9. ARM templates](#9-arm-templates)
- [10. Azure RBAC (not available in 0.16.0)](#10-azure-rbac-not-available-in-0160)
- [11. User and application identities](#11-user-and-application-identities)
- [12. Signing in as a user or as an app](#12-signing-in-as-a-user-or-as-an-app)
- [13. Load balancer](#13-load-balancer)
- [Where floci-az differs from Azure](#where-floci-az-differs-from-azure)

---

## Setup

floci-az **0.16.0** (`floci/floci-az:latest`) in Docker, listening on `127.0.0.1:4577`, with the
Docker socket mounted (AKS starts real k3s containers through it):

```console
$ docker run -d --name floci-az-lab016 -p 127.0.0.1:4577:4577 \
    -v /var/run/docker.sock:/var/run/docker.sock floci/floci-az:latest
$ curl -s localhost:4577/_floci/health
{"status":"UP","version":"0.16.0","edition":"floci-az-always-free"}
```

Each service is either **real** (it starts containers) or **mocked** (ARM state only). With the
defaults:

| Service | Mode | What that means |
|---|---|---|
| Entra ID, Graph, Key Vault, managed identity, ARM, deployments | in-process | fully working HTTP APIs |
| AKS | **real** | one `rancher/k3s` container per cluster |
| Virtual machines | mocked | power state only. `FLOCI_AZ_SERVICES_VM_MOCKED=false` backs each VM with a container |
| Container Apps | mocked | ARM state and revisions, no containers, no ingress. `FLOCI_AZ_SERVICES_CONTAINER_APPS_MOCKED=false` runs them |
| Virtual networks | control plane only | stored and returned, no packets, no isolation |

The fixed ids of the seeded directory:

| Name | Value |
|---|---|
| tenant | `00000000-0000-0000-0000-000000000002` |
| subscription | `00000000-0000-0000-0000-000000000001` |
| seeded dev app, `client_id` | `11111111-1111-1111-1111-111111111111`, secret `floci-az-dev-secret` |
| its service principal | `33333333-3333-3333-3333-333333333333` |
| seeded user | `dev-user@floci-az.local`, object id `9cec5cf5-e134-313d-b71e-b51b1cce62e2` |
| seeded group | `44444444-4444-4444-4444-444444444444` |

**How the exchanges are shown.** The requests were sent by a small Python script (`http.client`), so
each one is exactly what went on the wire, shown as an HTTP message:

- **Form bodies** (`application/x-www-form-urlencoded`) are shown URL-decoded, one parameter per
  line starting with `&`. On the wire they are one line.
- **JSON bodies** are indented for reading.
- **Response headers:** all are shown except `Date`, `Content-Length` and `Connection`.
- **Bearer tokens.** Each token appears in full in the response that issued it, followed by its
  decoded header and claims. When a later request sends the same token, the `Authorization` header
  names it instead: `$ARM_TOKEN` (an app-only token for `https://management.azure.com`, from the
  seeded app), `$GRAPH_TOKEN` (the same for `https://graph.microsoft.com`), `$VAULT_TOKEN` (for
  `https://vault.azure.net`) and `$USER_TOKEN` (§11). Each section's script fetched fresh ones, the
  same way as the client credentials request in §1.
- **A body sent twice** (the ARM templates in §9 and §13) is shown in full the first time.
- **Responses longer than 60 lines** are folded; click to open them.

---

## 1. Entra ID

**Discovery.** Clients configure themselves from this document:

```http
GET /00000000-0000-0000-0000-000000000002/v2.0/.well-known/openid-configuration HTTP/1.1
Host: 127.0.0.1:4577
```

<details><summary>Response (63 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "issuer": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "authorization_endpoint": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize",
  "token_endpoint": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/oauth2/v2.0/token",
  "userinfo_endpoint": "http://127.0.0.1:4577/oidc/userinfo",
  "end_session_endpoint": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/oauth2/v2.0/logout",
  "jwks_uri": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/discovery/v2.0/keys",
  "response_types_supported": [
    "code"
  ],
  "response_modes_supported": [
    "query",
    "fragment"
  ],
  "subject_types_supported": [
    "pairwise"
  ],
  "id_token_signing_alg_values_supported": [
    "RS256"
  ],
  "scopes_supported": [
    "openid",
    "profile",
    "email",
    "offline_access"
  ],
  "token_endpoint_auth_methods_supported": [
    "client_secret_post",
    "client_secret_basic",
    "private_key_jwt"
  ],
  "grant_types_supported": [
    "authorization_code",
    "client_credentials",
    "password",
    "refresh_token"
  ],
  "http_logout_supported": true,
  "frontchannel_logout_supported": true,
  "request_uri_parameter_supported": false,
  "tenant_region_scope": "NA",
  "cloud_instance_name": "microsoftonline.com",
  "claims_supported": [
    "sub",
    "iss",
    "aud",
    "exp",
    "iat",
    "nbf",
    "oid",
    "tid",
    "ver",
    "appid",
    "azp",
    "scp",
    "idtyp",
    "uti"
  ]
}
```

</details>

**App-only token (client credentials).** The scope `{resource}/.default` becomes the audience:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=11111111-1111-1111-1111-111111111111
&client_secret=floci-az-dev-secret
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiIzMzMzMzMzMy0zMzMzLTMzMzMtMzMzMy0zMzMzMzMzMzMzMzMiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tIiwiZXhwIjoxNzk2MzYyMTE2LCJpYXQiOjE3OTYzNTg1MTcsIm5iZiI6MTc5NjM1ODUxNywib2lkIjoiMzMzMzMzMzMtMzMzMy0zMzMzLTMzMzMtMzMzMzMzMzMzMzMzIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiMTExMTExMTEtMTExMS0xMTExLTExMTEtMTExMTExMTExMTExIiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiJldXJZNXlhdElQT19Ld3NqUjJ2VEFRIn0.IBzxjkfOP6BvRpITqps3Wq6ZtgSIMHQV8Qe7dnWYJ97UQcf9SRLS4rlZTgMF0XOXZtQ3zp5KMT4BIoRSwlf11NKrF82VshCpm5WrFnTTXeIhi50j2qhNKyzo7RrHmDYwGov4-8vb_LtVBwTrRCx2RTWAOcidCNdzqzPmagrv1JXIGtRgUhcVo04CtQmUXv9GMnyqFvnnk--w6sgTtxWIdPiq0yGddWMbEfRAfYozlBL7_itc2jKIdrP2aKYQw2SZBFlQxJqW2sd_53mP4kEwEfUwulqDuSjyvGT_1nbKXG3GQb26xJQvY-UA3WgzaSYJ5uu7r9z2ZZGiU-A8EuZbCQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "33333333-3333-3333-3333-333333333333",
  "aud": "https://management.azure.com",
  "exp": 1796362116,
  "iat": 1796358517,
  "nbf": 1796358517,
  "oid": "33333333-3333-3333-3333-333333333333",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "idtyp": "app",
  "uti": "eurY5yatIPO_KwsjR2vTAQ"
}
```

- `sub` and `oid` are the app's **service principal** (`33333333-…`); `azp` is the v2 name for the
  client id; `idtyp: app` marks a token with no user in it.
- This is the token the later sections call `$ARM_TOKEN`.

**The v1 endpoint** (`/oauth2/token`, `resource=` instead of `scope=`) gives the v1 shape: `ver:
1.0`, `appid` instead of `azp`, and an issuer without `/v2.0`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=11111111-1111-1111-1111-111111111111
&client_secret=floci-az-dev-secret
&resource=https://vault.azure.net
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyLyIsInN1YiI6IjMzMzMzMzMzLTMzMzMtMzMzMy0zMzMzLTMzMzMzMzMzMzMzMyIsImF1ZCI6Imh0dHBzOi8vdmF1bHQuYXp1cmUubmV0IiwiZXhwIjoxNzk2MzYyMTE2LCJpYXQiOjE3OTYzNTg1MTcsIm5iZiI6MTc5NjM1ODUxNywib2lkIjoiMzMzMzMzMzMtMzMzMy0zMzMzLTMzMzMtMzMzMzMzMzMzMzMzIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMS4wIiwiYXBwaWQiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJpZHR5cCI6ImFwcCIsInV0aSI6Im40c3ZfeFZpcElUcXNMdWF6R1VfVEEifQ.kzaVRn9NqZPjoXPiF0m9U0OZu1Ke7Hyhs5UhaG3NlQoS3mdF2c_u1C6_Cg7GEtvW-86xHqcx0t_MujKy56t-rUjzRFvuK2jd4UMR0OZfS_usOQHHEd95hc26imr-ls4JyCtXsOntHRObEFfeh4QKryGBVgYLg2ZC-jccHp8UdkgZTOVF_ILzViAD7mbANNRzC9a5iCiOxO6ON5sdZYEzfJ9vD9o-pUiId478tswixEIYnLIsiWY8lG7nuneo7mxW-tHT-iyQUNvIx_Q31GW0hNjZcr3fn5qbogigbo3jnFLUI5T78Y7IRSNZcoKKpjtToAGnzpzDaCRxdU7VGwm7dw"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/",
  "sub": "33333333-3333-3333-3333-333333333333",
  "aud": "https://vault.azure.net",
  "exp": 1796362116,
  "iat": 1796358517,
  "nbf": 1796358517,
  "oid": "33333333-3333-3333-3333-333333333333",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "11111111-1111-1111-1111-111111111111",
  "idtyp": "app",
  "uti": "n4sv_xVipITqsLuazGU_TA"
}
```

**Verifying a token** with the public key from the JWKS. `x5c` is the certificate holding the key,
and `kid` matches the token header's `kid`:

```http
GET /00000000-0000-0000-0000-000000000002/discovery/v2.0/keys HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "keys": [
    {
      "kty": "RSA",
      "use": "sig",
      "alg": "RS256",
      "kid": "nrXbmJglHTN88SZj4c9NA-wk",
      "n": "r8vjdck2bEdmOp44j9WXOb7W4msKqoashhtKhyDg2q2jALt-HwqfOxpS2iGhKPTvTqXlNXNLZTsAaYZ5FW_y2FUoeh2VRuSgrqWE5847UBhUL8LIeXYng1clxs6wCKv74Cq17UQpXZnbiw2NR1rQPp9hyJ4oWjrTz_ZSmAMBcsAKz8N5_oZ3eFdIb_6DG47mTHk6sEC2zXOqHrTCqerp8oQE5axn04QvuzPI81IQFzLxlDdM0E7fXx54BcHNV-IRC3_JVSRup0g51oy-5ClwhSwMBZ1WgT7Oyei_gPLOM3dVuqjTRZZ0iN--3nwNNWQWPtf5TPOAqFhgV7VFWS0Bnw",
      "e": "AQAB",
      "x5c": [
        "MIIC3DCCAcSgAwIBAgIQO8sUIQbpijQNbe7+Uh6MyTANBgkqhkiG9w0BAQsFADAZMRcwFQYDVQQDDA5mbG9jaS1hei1lbnRyYTAeFw0yNjEyMDQwNDI4MzdaFw0zNjEyMDEwNDI4MzdaMBkxFzAVBgNVBAMMDmZsb2NpLWF6LWVudHJhMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAr8vjdck2bEdmOp44j9WXOb7W4msKqoashhtKhyDg2q2jALt+HwqfOxpS2iGhKPTvTqXlNXNLZTsAaYZ5FW/y2FUoeh2VRuSgrqWE5847UBhUL8LIeXYng1clxs6wCKv74Cq17UQpXZnbiw2NR1rQPp9hyJ4oWjrTz/ZSmAMBcsAKz8N5/oZ3eFdIb/6DG47mTHk6sEC2zXOqHrTCqerp8oQE5axn04QvuzPI81IQFzLxlDdM0E7fXx54BcHNV+IRC3/JVSRup0g51oy+5ClwhSwMBZ1WgT7Oyei/gPLOM3dVuqjTRZZ0iN++3nwNNWQWPtf5TPOAqFhgV7VFWS0BnwIDAQABoyAwHjAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIHgDANBgkqhkiG9w0BAQsFAAOCAQEAjytw6evyJrcGLJo6vJ487HzHXEFtgLzHOPxr5dmYRgggUVAqhQdCpwInrG5ZCN4wvid6Q6yRDmk17uaFYPxFSWTtX2wPMDR2Z+P0JmMuhsZdSX7bR3XGarDVQ+RQUDkjRgK8ULIK3jvCr5P/SZQiET/Pgcsl8a6Hum0TEuKVEouyfqbS4xhYkSdbq18dAZ0oCuo9iPDWhJmP4bpwvDDRjF9jy65pNTM40Eb4e376OfEVS31umwiS9m8ZwW6bxTdZjBLOX0lz0GEi8IDn2LXZ+/szcTecCcedW3M3NEb6aNI8MkODGNxKmdFirZuNwlXTkcsuQ/mZe94x+j9wMOjC4Q=="
      ],
      "x5t": "zYz4mHdISO9z035SPzRllbgD-3s"
    }
  ]
}
```

```console
$ # jwks-cert.pem = x5c[0] wrapped in BEGIN/END CERTIFICATE lines
$ # header.payload = the first two parts of $ARM_TOKEN; sig.bin = the third, base64url-decoded
$ openssl x509 -in jwks-cert.pem -pubkey -noout > k.pub
$ openssl dgst -sha256 -verify k.pub -signature sig.bin header.payload
Verified OK
$ # the same signature over a payload with one claim changed ("oid":"evil")
$ openssl dgst -sha256 -verify k.pub -signature sig.bin bad.hp
Verification failure
```

**Browser sign-in: authorization code + PKCE.** There's no login page: `/authorize` approves the
seeded dev user (or the `login_hint` user) and redirects straight back with a code. The
`code_challenge` is the base64url SHA-256 of the verifier `ywP_uydf5B6Tv8eo2_iNnvPP_wMGLq7CTmo0d2swh_8`:

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?client_id=11111111-1111-1111-1111-111111111111&redirect_uri=https%3A%2F%2Fapp.local%2Fcallback&response_type=code&scope=openid+profile+offline_access+https%3A%2F%2Fmanagement.azure.com%2Fuser_impersonation&state=xyz&nonce=n-123&code_challenge=yngjkkwzhrLt-ecEwqxtH8kJkD5wBUVq_iBBw1owc9E&code_challenge_method=S256 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 302 Found
Location: https://app.local/callback?code=e89a099f-08c0-427b-8192-9535f1b05528&state=xyz
```

Redeeming it with the wrong `code_verifier` fails:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=11111111-1111-1111-1111-111111111111
&code=e89a099f-08c0-427b-8192-9535f1b05528
&redirect_uri=https://app.local/callback
&code_verifier=wrong-verifier-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "invalid_grant",
  "error_description": "AADSTS70000: code_verifier does not match the code_challenge\r\nTrace ID: 4c12adee-e05f-4014-9b0e-db3a87c66cfc\r\nCorrelation ID: b7c08dea-a5aa-440e-b563-20e0d1958720\r\nTimestamp: 2026-12-04 04:28:37Z",
  "error_codes": [
    70000
  ],
  "timestamp": "2026-12-04 04:28:37Z",
  "trace_id": "4c12adee-e05f-4014-9b0e-db3a87c66cfc",
  "correlation_id": "b7c08dea-a5aa-440e-b563-20e0d1958720",
  "error_uri": "https://login.microsoftonline.com/error?code=70000"
}
```

…and uses the code up, so the right verifier is refused too:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=11111111-1111-1111-1111-111111111111
&code=e89a099f-08c0-427b-8192-9535f1b05528
&redirect_uri=https://app.local/callback
&code_verifier=ywP_uydf5B6Tv8eo2_iNnvPP_wMGLq7CTmo0d2swh_8
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "invalid_grant",
  "error_description": "AADSTS70000: authorization code is invalid or has already been used\r\nTrace ID: 23ddc4c1-d60d-4462-a786-46c3d4727c6b\r\nCorrelation ID: 8d55f1ff-59ea-496d-bff3-f032d3104915\r\nTimestamp: 2026-12-04 04:28:37Z",
  "error_codes": [
    70000
  ],
  "timestamp": "2026-12-04 04:28:37Z",
  "trace_id": "23ddc4c1-d60d-4462-a786-46c3d4727c6b",
  "correlation_id": "8d55f1ff-59ea-496d-bff3-f032d3104915",
  "error_uri": "https://login.microsoftonline.com/error?code=70000"
}
```

A new code, redeemed with the right verifier, returns an access token, a refresh token and an ID
token:

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?client_id=11111111-1111-1111-1111-111111111111&redirect_uri=https%3A%2F%2Fapp.local%2Fcallback&response_type=code&scope=openid+profile+offline_access+https%3A%2F%2Fmanagement.azure.com%2Fuser_impersonation&state=xyz&nonce=n-123&code_challenge=yngjkkwzhrLt-ecEwqxtH8kJkD5wBUVq_iBBw1owc9E&code_challenge_method=S256 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 302 Found
Location: https://app.local/callback?code=bfbc8593-d83b-4568-a64e-d9c6f882e910&state=xyz
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=11111111-1111-1111-1111-111111111111
&code=bfbc8593-d83b-4568-a64e-d9c6f882e910
&redirect_uri=https://app.local/callback
&code_verifier=ywP_uydf5B6Tv8eo2_iNnvPP_wMGLq7CTmo0d2swh_8
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://management.azure.com/user_impersonation",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJleHAiOjE3OTYzNjIxMTYsImlhdCI6MTc5NjM1ODUxNywibmJmIjoxNzk2MzU4NTE3LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJzY3AiOiJvcGVuaWQgcHJvZmlsZSBodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tL3VzZXJfaW1wZXJzb25hdGlvbiIsInByZWZlcnJlZF91c2VybmFtZSI6ImRldi11c2VyQGZsb2NpLWF6LmxvY2FsIiwidXRpIjoiMjAybVhCTWxUYjFCX29sVkZUcDVqZyJ9.mkHOywD-gSQmzPu8RgIMDOSrNIVdRbOYRxnLjCCWw1-HH2dcJzEckiEk0SIvIiv3HN3O3DBUmJONbKMlxEA6fCMVQ3yB3n29WgWp5KGIRBY2yoIyaZgVR5Pv0yw2j_uJD43OlCvNZdsqyb8BCIYF0GgKsFvmmSnNt2_WzA3LgyFmkDGXz47A5rMnwACnLNi95bFniPpTDOP8pYN5uNtvZSxa0Z4hCyC7UwqqmUQXve7QutfDPEaMPSxqSxhVKZKehb-kSirwSu3FKgrTv6taXb55yMWoQTWnJNzK9aysfQ_10y01PQggIk9bLWwfZJlZfpqsNSI-giQ6NiuI11z8_A",
  "refresh_token": "n3xy-g2n08cIigC_JU79klyp--2p4GqXOB-A_vB_RYE",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJleHAiOjE3OTYzNjIxMTYsImlhdCI6MTc5NjM1ODUxNywibmJmIjoxNzk2MzU4NTE3LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJzY3AiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tL3VzZXJfaW1wZXJzb25hdGlvbiIsIm5vbmNlIjoibi0xMjMiLCJuYW1lIjoiZmxvY2ktYXogZGV2IHVzZXIiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJkZXYtdXNlckBmbG9jaS1hei5sb2NhbCIsImVtYWlsIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJyMmZCQzZDUTdVWVNraGZJX2hwZGF3In0.n42sVC4eH8j5D1UOlMgC4LBE73L8FFJRdxjkn9IQYdI4h78f6fxzmPir2IqdpUznzw9GqF_XtNXPYJNrPjfqZLBe6LSZxpA66PXdUKHgG_ldHv4JPxSppyQu9QwbSCQgXnCKVfGstgAGU6rZfc3nLWxyND7VKIwUj94ZgxUdsdHu0I9ImBJ9_k8HttdUYwZyqBPY55f2r4wzDlvBoYmi9aAgxsVro7AJyhX8SXwEY_GyXzPLRbGYA3B6Z3su1o-KCuDExeGl3TxEaJmg5DDZuiOPbqwsYjakJ5lGMv09f61W49JVLk382pRzV8QXiE_yBT_xYkdS3PKNWmgp5exC_A"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "11111111-1111-1111-1111-111111111111",
  "exp": 1796362116,
  "iat": 1796358517,
  "nbf": 1796358517,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "scp": "openid profile https://management.azure.com/user_impersonation",
  "preferred_username": "dev-user@floci-az.local",
  "uti": "202mXBMlTb1B_olVFTp5jg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "11111111-1111-1111-1111-111111111111",
  "exp": 1796362116,
  "iat": 1796358517,
  "nbf": 1796358517,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "scp": "https://management.azure.com/user_impersonation",
  "nonce": "n-123",
  "name": "floci-az dev user",
  "preferred_username": "dev-user@floci-az.local",
  "email": "dev-user@floci-az.local",
  "uti": "r2fBC6CQ7UYSkhfI_hpdaw"
}
```

- **The ID token is right:** `aud` is the client, and `nonce` echoes the request (MSAL rejects a
  mismatch).
- **The user's *access* token isn't shaped like Azure's.** Azure would issue
  `aud: https://management.azure.com` and `scp: user_impersonation`. floci-az puts the client id in
  `aud` and the full scope URLs in `scp`. The password grant (ROPC) does the same (§11).

**Refresh, asking for another resource.** The refresh token gets a token for Graph instead:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=refresh_token
&client_id=11111111-1111-1111-1111-111111111111
&refresh_token=n3xy-g2n08cIigC_JU79klyp--2p4GqXOB-A_vB_RYE
&scope=https://graph.microsoft.com/User.Read
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "https://graph.microsoft.com/User.Read",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJleHAiOjE3OTYzNjIxMTYsImlhdCI6MTc5NjM1ODUxNywibmJmIjoxNzk2MzU4NTE3LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJzY3AiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20vVXNlci5SZWFkIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJwOG8wbFg2RnYyMUxrTm1iQXk4Y3d3In0.cg4mvralsJdYhZuqXiO31MiXsv-Opx5oA9No_0W2_UjbqkoIqIiNj12q947SqLJhJjautNcLZhFrzhwrWQT8UAqPbtrScJd6X1gh1AcLksI2yu4-Uo5vlQdkSop168mAYIgCQU3yIWI5As1JJaF4EIZQJaUtv_GEP-XvGhs4LLZDxw2llYRshd1r2V-yemzvQOQlLq3fh_bSCva4G9id-JBIlDT-yqwYMnOjS4SfCcJTDaq0aEla8z9PYwdGYihsluQZlJ68_VTx37iZvEpaRZ4bcgszXkzfFg2iUSHVbKXiSja2_jchVfnsDiS7Ci1Yk-R1pZhCDf1vmf2x9akfCA",
  "refresh_token": "T3bMYfmRMBZzVrphb7QnPhnXCa5pxsCLgZzOoUlbChM"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "11111111-1111-1111-1111-111111111111",
  "exp": 1796362116,
  "iat": 1796358517,
  "nbf": 1796358517,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "scp": "https://graph.microsoft.com/User.Read",
  "preferred_username": "dev-user@floci-az.local",
  "uti": "p8o0lX6Fv21LkNmbAy8cww"
}
```

**Errors** are shaped like Entra's, with `AADSTS` codes, trace and correlation ids:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=urn:ietf:params:oauth:grant-type:device_code
&client_id=11111111-1111-1111-1111-111111111111
&device_code=anything
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "unsupported_grant_type",
  "error_description": "AADSTS70003: grant_type 'urn:ietf:params:oauth:grant-type:device_code' is not supported in this phase\r\nTrace ID: c5c0c30f-34cb-4633-8a7c-69b4a2059beb\r\nCorrelation ID: ac1ea499-af74-468e-b57d-702b83cea12e\r\nTimestamp: 2026-12-04 04:28:37Z",
  "error_codes": [
    70003
  ],
  "timestamp": "2026-12-04 04:28:37Z",
  "trace_id": "c5c0c30f-34cb-4633-8a7c-69b4a2059beb",
  "correlation_id": "ac1ea499-af74-468e-b57d-702b83cea12e",
  "error_uri": "https://login.microsoftonline.com/error?code=70003"
}
```

---

## 2. Microsoft Graph

A token for Graph has `aud: https://graph.microsoft.com`. Graph is served at `/v1.0/…`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=11111111-1111-1111-1111-111111111111
&client_secret=floci-az-dev-secret
&scope=https://graph.microsoft.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiIzMzMzMzMzMy0zMzMzLTMzMzMtMzMzMy0zMzMzMzMzMzMzMzMiLCJhdWQiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20iLCJleHAiOjE3OTYzNjIxMzQsImlhdCI6MTc5NjM1ODUzNSwibmJmIjoxNzk2MzU4NTM1LCJvaWQiOiIzMzMzMzMzMy0zMzMzLTMzMzMtMzMzMy0zMzMzMzMzMzMzMzMiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJpZHR5cCI6ImFwcCIsInV0aSI6IktBVFg3bXpPbEN2Q0VEa0lwa1dpeGcifQ.DPjcay5HY-_nwbwzQbqG82ZMPB0WQY370U3Z4aPEzGFy7FpWPG6z1qmuqx8klmFrhuuWcwiAiskg98KsYOAaAz2F27taLRK3WWItUrr6shvxIzgFC6OvYhqTAMOoUw_Ut84QNXFRJ3ABpclmppCDrAtLZ00sYcbBuW5txBgzrL003vsxf_kCla_VHg1NgQepfyFTxakMcJHiT1hwuqtgEd8JnTmXk3YtcHIaSwSke3wyPMJjC9OBOb7BYsLzB61kLJc4x15rsZR0wufnAGjzaL_c8XsKiQT6al5iDhgEfF7ol_yRM0wY1x55k1LzwO06DyvLV0svdmzshhdr_-bCrg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "33333333-3333-3333-3333-333333333333",
  "aud": "https://graph.microsoft.com",
  "exp": 1796362134,
  "iat": 1796358535,
  "nbf": 1796358535,
  "oid": "33333333-3333-3333-3333-333333333333",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "idtyp": "app",
  "uti": "KATX7mzOlCvCEDkIpkWixg"
}
```

**The seeded directory:**

```http
GET /v1.0/groups HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "@odata.type": "#microsoft.graph.group",
      "id": "44444444-4444-4444-4444-444444444444",
      "displayName": "floci-az dev group",
      "securityEnabled": true
    }
  ],
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#groups"
}
```

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%2711111111-1111-1111-1111-111111111111%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "11111111-1111-1111-1111-111111111111",
      "id": "33333333-3333-3333-3333-333333333333"
    }
  ]
}
```

**An app registration and its service principal.** Creating an application also creates its service
principal. They're two objects with different ids: the application's `id` is `5fa02364-…`, the
service principal's is `857845e3-…`, and both carry `appId` `fd31f3e8-…`:

```http
POST /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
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
  "id": "5fa02364-2b0e-4b39-86b9-1c837bf7cf8f",
  "deletedDateTime": null,
  "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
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

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%27fd31f3e8-6243-45eb-9ce0-7607db35ba61%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
      "id": "857845e3-11dc-3818-ae87-280fe21fe6c1"
    }
  ]
}
```

**A client secret** is returned once, in `secretText`:

```http
POST /v1.0/applications/5fa02364-2b0e-4b39-86b9-1c837bf7cf8f/addPassword HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "passwordCredential": {
    "displayName": "ci"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "customKeyIdentifier": null,
  "displayName": "ci",
  "endDateTime": "2028-12-03T04:28:55.185939795Z",
  "hint": "DsX",
  "keyId": "4e74159c-5f35-4165-b4d3-544402d7aca8",
  "secretText": "DsX4pitdJ4hk_5Hq-IdROC8h3K4jW6qBqoeMi~2K",
  "startDateTime": "2026-12-04T04:28:55.185939795Z",
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#microsoft.graph.passwordCredential"
}
```

Reading the application back shows the credential's metadata, with `secretText: null`:

```http
GET /v1.0/applications/5fa02364-2b0e-4b39-86b9-1c837bf7cf8f HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "5fa02364-2b0e-4b39-86b9-1c837bf7cf8f",
  "deletedDateTime": null,
  "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
  "displayName": "orders-api",
  "createdDateTime": "2026-12-04T04:28:55.181400878Z",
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
      "displayName": "ci",
      "endDateTime": "2028-12-03T04:28:55.185939795Z",
      "hint": "DsX",
      "keyId": "4e74159c-5f35-4165-b4d3-544402d7aca8",
      "secretText": null,
      "startDateTime": "2026-12-04T04:28:55.185939795Z"
    }
  ]
}
```

The new app gets its own token. `oid` and `sub` are the **service principal's** id
(`857845e3-…`), not the application object's (`5fa02364-…`), as in Azure:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=fd31f3e8-6243-45eb-9ce0-7607db35ba61
&client_secret=DsX4pitdJ4hk_5Hq-IdROC8h3K4jW6qBqoeMi~2K
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI4NTc4NDVlMy0xMWRjLTM4MTgtYWU4Ny0yODBmZTIxZmU2YzEiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tIiwiZXhwIjoxNzk2MzYyMTM1LCJpYXQiOjE3OTYzNTg1MzYsIm5iZiI6MTc5NjM1ODUzNiwib2lkIjoiODU3ODQ1ZTMtMTFkYy0zODE4LWFlODctMjgwZmUyMWZlNmMxIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiZmQzMWYzZTgtNjI0My00NWViLTljZTAtNzYwN2RiMzViYTYxIiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiJtN2FiNmhncDFkV2tvb0RBcVhEcmVBIn0.cGK5XlhTnx8eUscqcfTy-X5l1jFwnzjZiUjLwEJP2DnPasmLP2XvmWuVToc-UGEnaORyRA4_7VPHWSOVnpBu40PBDbDQFJWbqbV0_XP90BVjw5tRY9_-K7gtFtxPuvcisKSmL1zr5RN3igggA81dHJQw4lIA3JAQcklVx6xBIf4W5-pznaUaGYUoReagT68tWnwAjsPUkh_Mi1TST9ts_gzVtDjaOGd03n_h5LgZWsOhAa9xA3Ezj1jZhEx0CyVKlrH9ZpBokcuPlebKZAhdZBJB0ovKyl109QYunaYjWckw-4fWPZdlocLPXV5m7ZViNxIOb_NoqMFq888xZbNcWg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "857845e3-11dc-3818-ae87-280fe21fe6c1",
  "aud": "https://management.azure.com",
  "exp": 1796362135,
  "iat": 1796358536,
  "nbf": 1796358536,
  "oid": "857845e3-11dc-3818-ae87-280fe21fe6c1",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
  "idtyp": "app",
  "uti": "m7ab6hgp1dWkooDAqXDreA"
}
```

**Group membership.** Tokens carry no `groups` claim; apps ask Graph:

```http
POST /v1.0/users/dev-user@floci-az.local/getMemberGroups HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "securityEnabledOnly": false
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#Collection(Edm.String)",
  "value": [
    "44444444-4444-4444-4444-444444444444"
  ]
}
```

Adding the new service principal to the group, then listing the group with its members:

```http
POST /v1.0/groups/44444444-4444-4444-4444-444444444444/members/$ref HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "@odata.id": "https://graph.microsoft.com/v1.0/directoryObjects/857845e3-11dc-3818-ae87-280fe21fe6c1"
}
```

```http
HTTP/1.1 204 No Content
```

```http
GET /v1.0/groups?$filter=id%20in%20%28%2744444444-4444-4444-4444-444444444444%27%29&$expand=members HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "@odata.type": "#microsoft.graph.group",
      "id": "44444444-4444-4444-4444-444444444444",
      "displayName": "floci-az dev group",
      "securityEnabled": true,
      "members": [
        {
          "@odata.type": "#microsoft.graph.servicePrincipal",
          "id": "857845e3-11dc-3818-ae87-280fe21fe6c1",
          "displayName": "orders-api",
          "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61"
        },
        {
          "@odata.type": "#microsoft.graph.user",
          "id": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
          "displayName": "floci-az dev user",
          "mail": "dev-user@floci-az.local",
          "userPrincipalName": "dev-user@floci-az.local"
        }
      ]
    }
  ],
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#groups(members())"
}
```

Graph also answered with **no token at all**:

```http
GET /v1.0/groups HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "@odata.type": "#microsoft.graph.group",
      "id": "44444444-4444-4444-4444-444444444444",
      "displayName": "floci-az dev group",
      "securityEnabled": true
    }
  ],
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#groups"
}
```

---

## 3. Resource groups and virtual networks

All of these are ARM `PUT`s to
`/subscriptions/{sub}/resourceGroups/{rg}/providers/{namespace}/{type}/{name}`.

**Resource group:**

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab",
  "name": "lab",
  "type": "Microsoft.Resources/resourceGroups",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

**NSG with one rule.** The response adds Azure's six default rules (`defaultSecurityRules`):

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "securityRules": [
      {
        "name": "allow-https",
        "properties": {
          "priority": 100,
          "direction": "Inbound",
          "access": "Allow",
          "protocol": "Tcp",
          "sourceAddressPrefix": "*",
          "sourcePortRange": "*",
          "destinationAddressPrefix": "*",
          "destinationPortRange": "443"
        }
      }
    ]
  }
}
```

<details><summary>Response (128 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg",
  "name": "web-nsg",
  "type": "Microsoft.Network/networkSecurityGroups",
  "location": "westeurope",
  "properties": {
    "securityRules": [
      {
        "name": "allow-https",
        "properties": {
          "priority": 100,
          "direction": "Inbound",
          "access": "Allow",
          "protocol": "Tcp",
          "sourceAddressPrefix": "*",
          "sourcePortRange": "*",
          "destinationAddressPrefix": "*",
          "destinationPortRange": "443",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/securityRules/allow-https"
      }
    ],
    "defaultSecurityRules": [
      {
        "name": "AllowVnetInBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/AllowVnetInBound",
        "properties": {
          "description": "Allow inbound traffic from all VMs in VNET",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "VirtualNetwork",
          "destinationAddressPrefix": "VirtualNetwork",
          "access": "Allow",
          "priority": 65000,
          "direction": "Inbound",
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "AllowAzureLoadBalancerInBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/AllowAzureLoadBalancerInBound",
        "properties": {
          "description": "Allow inbound traffic from azure load balancer",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "AzureLoadBalancer",
          "destinationAddressPrefix": "*",
          "access": "Allow",
          "priority": 65001,
          "direction": "Inbound",
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "DenyAllInBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/DenyAllInBound",
        "properties": {
          "description": "Deny all inbound traffic",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "*",
          "destinationAddressPrefix": "*",
          "access": "Deny",
          "priority": 65500,
          "direction": "Inbound",
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "AllowVnetOutBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/AllowVnetOutBound",
        "properties": {
          "description": "Allow outbound traffic from all VMs to all VMs in VNET",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "VirtualNetwork",
          "destinationAddressPrefix": "VirtualNetwork",
          "access": "Allow",
          "priority": 65000,
          "direction": "Outbound",
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "AllowInternetOutBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/AllowInternetOutBound",
        "properties": {
          "description": "Allow outbound traffic from all VMs to Internet",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "*",
          "destinationAddressPrefix": "Internet",
          "access": "Allow",
          "priority": 65001,
          "direction": "Outbound",
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "DenyAllOutBound",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg/defaultSecurityRules/DenyAllOutBound",
        "properties": {
          "description": "Deny all outbound traffic",
          "protocol": "*",
          "sourcePortRange": "*",
          "destinationPortRange": "*",
          "sourceAddressPrefix": "*",
          "destinationAddressPrefix": "*",
          "access": "Deny",
          "priority": 65500,
          "direction": "Outbound",
          "provisioningState": "Succeeded"
        }
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

</details>

**VNet `10.10.0.0/16` with two subnets**, the NSG on `web`:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "addressSpace": {
      "addressPrefixes": [
        "10.10.0.0/16"
      ]
    },
    "subnets": [
      {
        "name": "web",
        "properties": {
          "addressPrefix": "10.10.1.0/24",
          "networkSecurityGroup": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg"
          }
        }
      },
      {
        "name": "data",
        "properties": {
          "addressPrefix": "10.10.2.0/24"
        }
      }
    ]
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub",
  "name": "hub",
  "type": "Microsoft.Network/virtualNetworks",
  "location": "westeurope",
  "properties": {
    "addressSpace": {
      "addressPrefixes": [
        "10.10.0.0/16"
      ]
    },
    "subnets": [
      {
        "name": "web",
        "properties": {
          "addressPrefix": "10.10.1.0/24",
          "networkSecurityGroup": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkSecurityGroups/web-nsg"
          },
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
      },
      {
        "name": "data",
        "properties": {
          "addressPrefix": "10.10.2.0/24",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/data"
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

**A public IP and a NIC** in the `web` subnet:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "publicIPAllocationMethod": "Static"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip",
  "name": "vm1-pip",
  "type": "Microsoft.Network/publicIPAddresses",
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "publicIPAllocationMethod": "Static",
    "ipAddress": "20.0.0.4",
    "provisioningState": "Succeeded"
  }
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "ipConfigurations": [
      {
        "name": "ipconfig1",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
          },
          "privateIPAllocationMethod": "Dynamic",
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip"
          }
        }
      }
    ]
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic",
  "name": "vm1-nic",
  "type": "Microsoft.Network/networkInterfaces",
  "location": "westeurope",
  "properties": {
    "ipConfigurations": [
      {
        "name": "ipconfig1",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
          },
          "privateIPAllocationMethod": "Dynamic",
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip"
          },
          "privateIPAddress": "10.0.0.4",
          "primary": true,
          "provisioningState": "Succeeded"
        }
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

The NIC's address isn't taken from its subnet: `10.0.0.4` in a subnet of `10.10.1.0/24`. Azure
would give `10.10.1.4`: the first 4 addresses of a subnet are reserved.

Two subnets Azure would refuse were accepted. One outside the VNet's address space:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/bad?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "addressPrefix": "192.168.0.0/24"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/bad",
  "name": "bad",
  "type": "Microsoft.Network/virtualNetworks/subnets",
  "properties": {
    "addressPrefix": "192.168.0.0/24",
    "provisioningState": "Succeeded"
  }
}
```

…and one overlapping `web`:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/overlap?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "addressPrefix": "10.10.1.128/25"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/overlap",
  "name": "overlap",
  "type": "Microsoft.Network/virtualNetworks/subnets",
  "properties": {
    "addressPrefix": "10.10.1.128/25",
    "provisioningState": "Succeeded"
  }
}
```

Network resources are stored and returned only. No packets flow, NSG rules aren't enforced, and
nothing is routed.

---

## 4. Virtual machines

**Creating a VM** with a system-assigned identity:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "identity": {
    "type": "SystemAssigned"
  },
  "properties": {
    "hardwareProfile": {
      "vmSize": "Standard_B2s"
    },
    "storageProfile": {
      "imageReference": {
        "publisher": "Canonical",
        "offer": "ubuntu-24_04-lts",
        "sku": "server",
        "version": "latest"
      },
      "osDisk": {
        "createOption": "FromImage"
      }
    },
    "osProfile": {
      "computerName": "vm1",
      "adminUsername": "azureuser",
      "linuxConfiguration": {
        "disablePasswordAuthentication": true,
        "ssh": {
          "publicKeys": [
            {
              "path": "/home/azureuser/.ssh/authorized_keys",
              "keyData": "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIlabkeyonly lab"
            }
          ]
        }
      }
    },
    "networkProfile": {
      "networkInterfaces": [
        {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic"
        }
      ]
    }
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1",
  "name": "vm1",
  "type": "Microsoft.Compute/virtualMachines",
  "location": "westeurope",
  "properties": {
    "hardwareProfile": {
      "vmSize": "Standard_B2s"
    },
    "storageProfile": {
      "imageReference": {
        "publisher": "Canonical",
        "offer": "ubuntu-24_04-lts",
        "sku": "server",
        "version": "latest"
      },
      "osDisk": {
        "createOption": "FromImage"
      }
    },
    "osProfile": {
      "computerName": "vm1",
      "adminUsername": "azureuser",
      "linuxConfiguration": {
        "disablePasswordAuthentication": true,
        "ssh": {
          "publicKeys": [
            {
              "path": "/home/azureuser/.ssh/authorized_keys",
              "keyData": "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIlabkeyonly lab"
            }
          ]
        }
      }
    },
    "networkProfile": {
      "networkInterfaces": [
        {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic"
        }
      ]
    },
    "vmId": "7602ed7d-9bf4-4ef6-9ba7-2a393aae4155",
    "provisioningState": "Succeeded",
    "timeCreated": "2026-12-04T04:29:28.517311713Z"
  }
}
```

The `PUT` response echoes `identity`, but a `GET` returns the VM without it:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1",
  "name": "vm1",
  "type": "Microsoft.Compute/virtualMachines",
  "location": "westeurope",
  "properties": {
    "hardwareProfile": {
      "vmSize": "Standard_B2s"
    },
    "storageProfile": {
      "imageReference": {
        "publisher": "Canonical",
        "offer": "ubuntu-24_04-lts",
        "sku": "server",
        "version": "latest"
      },
      "osDisk": {
        "createOption": "FromImage"
      }
    },
    "osProfile": {
      "computerName": "vm1",
      "adminUsername": "azureuser",
      "linuxConfiguration": {
        "disablePasswordAuthentication": true,
        "ssh": {
          "publicKeys": [
            {
              "path": "/home/azureuser/.ssh/authorized_keys",
              "keyData": "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIlabkeyonly lab"
            }
          ]
        }
      }
    },
    "networkProfile": {
      "networkInterfaces": [
        {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic"
        }
      ]
    },
    "vmId": "7602ed7d-9bf4-4ef6-9ba7-2a393aae4155",
    "provisioningState": "Succeeded",
    "timeCreated": "2026-12-04T04:29:28.517311713Z"
  }
}
```

**Power states follow Azure's.** `powerOff`, `start` and `deallocate` are asynchronous (`202` with
`Azure-AsyncOperation` and `Location` to poll); the instance view shows the result:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/instanceView?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "computerName": "vm1",
  "osName": "Linux",
  "statuses": [
    {
      "level": "Info",
      "code": "ProvisioningState/succeeded",
      "displayStatus": "Provisioning succeeded"
    },
    {
      "level": "Info",
      "code": "PowerState/running",
      "displayStatus": "VM running"
    }
  ]
}
```

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/powerOff?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 202 Accepted
Azure-AsyncOperation: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/19990b5a-65cb-421f-aef5-b5f9c56798b5?api-version=2024-11-01&monitor=true
Location: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/19990b5a-65cb-421f-aef5-b5f9c56798b5?api-version=2024-11-01&monitor=true
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/instanceView?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "computerName": "vm1",
  "osName": "Linux",
  "statuses": [
    {
      "level": "Info",
      "code": "ProvisioningState/succeeded",
      "displayStatus": "Provisioning succeeded"
    },
    {
      "level": "Info",
      "code": "PowerState/stopped",
      "displayStatus": "VM stopped"
    }
  ]
}
```

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/start?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 202 Accepted
Azure-AsyncOperation: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/520417d0-97ea-41c3-adb6-ee620ef2eb6f?api-version=2024-11-01&monitor=true
Location: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/520417d0-97ea-41c3-adb6-ee620ef2eb6f?api-version=2024-11-01&monitor=true
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/instanceView?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "computerName": "vm1",
  "osName": "Linux",
  "statuses": [
    {
      "level": "Info",
      "code": "ProvisioningState/succeeded",
      "displayStatus": "Provisioning succeeded"
    },
    {
      "level": "Info",
      "code": "PowerState/running",
      "displayStatus": "VM running"
    }
  ]
}
```

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/deallocate?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 202 Accepted
Azure-AsyncOperation: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/f6a68bb7-fc78-4742-987a-820b1c1d510b?api-version=2024-11-01&monitor=true
Location: http://localhost:4577/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Compute/locations/westeurope/operations/f6a68bb7-fc78-4742-987a-820b1c1d510b?api-version=2024-11-01&monitor=true
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/instanceView?api-version=2024-11-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "computerName": "vm1",
  "osName": "Linux",
  "statuses": [
    {
      "level": "Info",
      "code": "ProvisioningState/succeeded",
      "displayStatus": "Provisioning succeeded"
    },
    {
      "level": "Info",
      "code": "PowerState/deallocated",
      "displayStatus": "VM deallocated"
    }
  ]
}
```

`stopped` still holds the compute (and is billed in Azure); `deallocated` releases it.

**The system-assigned identity** can be read from its own endpoint, with a `principalId` and a
`clientId` derived from the VM's id:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/providers/Microsoft.ManagedIdentity/identities/default?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/providers/Microsoft.ManagedIdentity/identities/default",
  "name": "default",
  "type": "Microsoft.ManagedIdentity/identities",
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "principalId": "cc73e3d5-8cfb-3fa6-852c-1e2d31a74a0e",
    "clientId": "b19a83d8-19ab-33b0-a5f4-a890be60b0f8",
    "clientSecretUrl": "http://127.0.0.1:4577/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Compute/virtualMachines/vm1/providers/Microsoft.ManagedIdentity/identities/default/credentials"
  }
}
```

**The NIC doesn't record which VM uses it** (Azure fills in `properties.virtualMachine`):

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic",
  "name": "vm1-nic",
  "type": "Microsoft.Network/networkInterfaces",
  "location": "westeurope",
  "properties": {
    "ipConfigurations": [
      {
        "name": "ipconfig1",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
          },
          "privateIPAllocationMethod": "Dynamic",
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip"
          },
          "privateIPAddress": "10.0.0.4",
          "primary": true,
          "provisioningState": "Succeeded"
        }
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

---

## 5. Managed identity

**A user-assigned identity** gets two ids. `principalId` is its object id in Entra (used in role
assignments); `clientId` is its app id (used to ask for tokens):

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id",
  "name": "orders-id",
  "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
  "location": "westeurope",
  "tags": {},
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "principalId": "fbac7462-f638-4afa-98f5-a94cbf7fac65",
    "clientId": "8544efa1-f751-4390-9225-4e42de384f8a"
  }
}
```

In Azure a managed identity **is a service principal** of type `ManagedIdentity`: `principalId` is
that service principal's object id and `clientId` is its `appId` (see
[azure.md §4](azure.md#a-managed-identity-is-a-service-principal)). floci-az doesn't link the two.

A lookup by the identity's `clientId` returns a placeholder service principal, `…0010`:

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%278544efa1-f751-4390-9225-4e42de384f8a%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "8544efa1-f751-4390-9225-4e42de384f8a",
      "id": "00000000-0000-0000-0000-000000000010"
    }
  ]
}
```

…and Graph returns the same placeholder for an `appId` that doesn't exist at all:

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%27deadbeef-0000-0000-0000-000000000099%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "deadbeef-0000-0000-0000-000000000099",
      "id": "00000000-0000-0000-0000-000000000010"
    }
  ]
}
```

There's no service principal under the identity's `principalId`:

```http
GET /v1.0/servicePrincipals/fbac7462-f638-4afa-98f5-a94cbf7fac65 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/servicePrincipals/fbac7462-f638-4afa-98f5-a94cbf7fac65"
  }
}
```

There's no app registration either, as in Azure:

```http
GET /v1.0/applications?$filter=appId%20eq%20%278544efa1-f751-4390-9225-4e42de384f8a%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications",
  "value": []
}
```

Azure would return one service principal with `id` = `principalId` (`fbac7462-…`) and
`servicePrincipalType: ManagedIdentity`. Tokens are still right: the IMDS token below carries
`oid` = `principalId` and `appid` = `clientId`.

**A federated identity credential** for Workload Identity, trusting one AKS ServiceAccount:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id/federatedIdentityCredentials/orders-sa?api-version=2023-01-31 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "issuer": "https://oidc.prod-aks.azure.com/abc/",
    "subject": "system:serviceaccount:orders:orders-api",
    "audiences": [
      "api://AzureADTokenExchange"
    ]
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id/federatedIdentityCredentials/orders-sa",
  "name": "orders-sa",
  "type": "Microsoft.ManagedIdentity/userAssignedIdentities/federatedIdentityCredentials",
  "properties": {
    "issuer": "https://oidc.prod-aks.azure.com/abc/",
    "subject": "system:serviceaccount:orders:orders-api",
    "audiences": [
      "api://AzureADTokenExchange"
    ]
  }
}
```

**IMDS**, the endpoint an app inside Azure calls (`169.254.169.254` in Azure). Without the
`Metadata: true` header it refuses:

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01&resource=https%3A%2F%2Fvault.azure.net&client_id=8544efa1-f751-4390-9225-4e42de384f8a HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
Www-Authenticate: Basic realm="managed-identity"

{
  "error": "invalid_request",
  "error_description": "Required metadata header not specified"
}
```

With the header:

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01&resource=https%3A%2F%2Fvault.azure.net&client_id=8544efa1-f751-4390-9225-4e42de384f8a HTTP/1.1
Host: 127.0.0.1:4577
Metadata: true
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyLyIsInN1YiI6ImZiYWM3NDYyLWY2MzgtNGFmYS05OGY1LWE5NGNiZjdmYWM2NSIsImF1ZCI6Imh0dHBzOi8vdmF1bHQuYXp1cmUubmV0IiwiZXhwIjoxNzk2MzYyMTY3LCJpYXQiOjE3OTYzNTg1NjgsIm5iZiI6MTc5NjM1ODU2OCwib2lkIjoiZmJhYzc0NjItZjYzOC00YWZhLTk4ZjUtYTk0Y2JmN2ZhYzY1IiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMS4wIiwiYXBwaWQiOiI4NTQ0ZWZhMS1mNzUxLTQzOTAtOTIyNS00ZTQyZGUzODRmOGEiLCJpZHR5cCI6ImFwcCIsInhtc19taXJpZCI6Ii9zdWJzY3JpcHRpb25zLzAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMS9yZXNvdXJjZUdyb3Vwcy9sYWIvcHJvdmlkZXJzL01pY3Jvc29mdC5NYW5hZ2VkSWRlbnRpdHkvdXNlckFzc2lnbmVkSWRlbnRpdGllcy9vcmRlcnMtaWQiLCJ1dGkiOiJsdDhMYldxdFRHa2xGa3kzeWtNTkNnIn0.pU3qvajDSJVaKzPJx6Qc68g5lNiRl8A1Ayj1b7E-IeXtPUqNe8bVknIkLVMfvfZHWCx7rh3UoAXH6m05canQkKTmRJi6ZEPfu4EfoLDg9kpS5tPRZCpuOt4LkIo9drnDVKyBq3IOwQvq9ecz8rcBFxINtfDcHpna-7FiEUrRiJYbcusjrvdQJ9TuW-NJgU9q54e9eg6AeLImOYo963wmEKRscdUZ-F0ZzZX95aNg2mie7ng16KxWl8SfVPJaUEqYLAhGY06rqr_pP1tfn2CaIUHlosPSi1ZoQsMVrk15KOt-U2lsxaz-FIy_KXnFQSMv0VWBg1qHJSM7doRPTONrCA",
  "client_id": "8544efa1-f751-4390-9225-4e42de384f8a",
  "expires_in": "3599",
  "expires_on": "1796362167",
  "ext_expires_in": "3599",
  "not_before": "1796358568",
  "resource": "https://vault.azure.net",
  "token_type": "Bearer"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/",
  "sub": "fbac7462-f638-4afa-98f5-a94cbf7fac65",
  "aud": "https://vault.azure.net",
  "exp": 1796362167,
  "iat": 1796358568,
  "nbf": 1796358568,
  "oid": "fbac7462-f638-4afa-98f5-a94cbf7fac65",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "8544efa1-f751-4390-9225-4e42de384f8a",
  "idtyp": "app",
  "xms_mirid": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/orders-id",
  "uti": "lt8LbWqtTGklFky3ykMNCg"
}
```

- **`Metadata: true` is required**, as in Azure. A server tricked into fetching a URL (SSRF) can't
  add that header, so it can't steal the identity's token.
- **`oid` = the identity's `principalId`** (`fbac7462-…`), `appid` = its `clientId`, and
  `xms_mirid` names the identity's resource id.
- **IMDS returns every number as a string** (`"expires_in": "3599"`), as Azure does.

**The Workload Identity exchange isn't verified.** An unsigned assertion (`alg: none`, empty
signature) from an issuer no credential trusts still got a token. Decoded, the assertion is
`{"alg":"none","typ":"JWT"}` `{"iss":"https://evil.example/","sub":"attacker","aud":"api://AzureADTokenExchange","exp":4102444800}`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=8544efa1-f751-4390-9225-4e42de384f8a
&client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer
&client_assertion=eyJhbGciOiJub25lIiwidHlwIjoiSldUIn0.eyJpc3MiOiJodHRwczovL2V2aWwuZXhhbXBsZS8iLCJzdWIiOiJhdHRhY2tlciIsImF1ZCI6ImFwaTovL0F6dXJlQURUb2tlbkV4Y2hhbmdlIiwiZXhwIjo0MTAyNDQ0ODAwfQ.
&scope=https://vault.azure.net/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiJlNjcwN2JmNC0wYjE5LTNjMjUtYmU4NC02MjJhNTFmZWQ5NjYiLCJhdWQiOiJodHRwczovL3ZhdWx0LmF6dXJlLm5ldCIsImV4cCI6MTc5NjM2MjE2NywiaWF0IjoxNzk2MzU4NTY4LCJuYmYiOjE3OTYzNTg1NjgsIm9pZCI6ImU2NzA3YmY0LTBiMTktM2MyNS1iZTg0LTYyMmE1MWZlZDk2NiIsInRpZCI6IjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMiIsInZlciI6IjIuMCIsImF6cCI6Ijg1NDRlZmExLWY3NTEtNDM5MC05MjI1LTRlNDJkZTM4NGY4YSIsImlkdHlwIjoiYXBwIiwidXRpIjoicTlPMlNIa0x1V3RBNWFEZS1VQzMzZyJ9.VikrK72xibbnrGM6nZn38pT1Y_IfrNQ-O4z6b8Y3kb1fS-ffSbrDOQ4XxL5b-8ivviGyBRfPmlvEIvnbOlpezpSDLJMtDGLrPhByFjgGxM8GpH-uy3Sl3-5dv6Aa8KneU3V99hr08o6ny1tabwQrjtn-MshKeMaAPJJDfDh-lCglBRpRtTszGZjO6fCV72lq7J8SvNKau7t0QIcvLHE-hdpvUvgl3_Xr6o4impL4w4vGyekEmiicyWuPFNy7aPLrwPEq-1C9lm2aGni06h3uPj6UJ2SPjJupSEYGENtYHwaRLpPHJ8pS-goCEILAnckM9fLm3HBoDTgOJABcX9eMAQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "e6707bf4-0b19-3c25-be84-622a51fed966",
  "aud": "https://vault.azure.net",
  "exp": 1796362167,
  "iat": 1796358568,
  "nbf": 1796358568,
  "oid": "e6707bf4-0b19-3c25-be84-622a51fed966",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8544efa1-f751-4390-9225-4e42de384f8a",
  "idtyp": "app",
  "uti": "q9O2SHkLuWtA5aDe-UC33g"
}
```

Azure would check the assertion's signature against the issuer's keys, and match `iss`, `sub` and
`aud` against a federated credential. floci-az stores federated credentials but never uses them, so
it can't show whether a federation is set up correctly. The token it issued isn't even the
identity's: `oid` is `e6707bf4-…`, an id derived from the `client_id`, not the `principalId`
(`fbac7462-…`) that IMDS put in its token.

---

## 6. Key Vault

Key Vault has two APIs: **ARM** (`Microsoft.KeyVault/vaults`) creates the vault, and the **data
plane** (`https://{vault}.vault.azure.net`, here `/{vault}-keyvault` on the emulator) holds
secrets, keys and certificates.

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/orders-kv?api-version=2023-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "sku": {
      "family": "A",
      "name": "standard"
    },
    "enableRbacAuthorization": true,
    "enableSoftDelete": true,
    "softDeleteRetentionInDays": 7,
    "enablePurgeProtection": true
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/orders-kv",
  "name": "orders-kv",
  "type": "Microsoft.KeyVault/vaults",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded",
    "tenantId": "00000000-0000-0000-0000-000000000002",
    "vaultUri": "https://orders-kv.vault.azure.net/",
    "enableSoftDelete": false,
    "accessPolicies": [],
    "sku": {
      "family": "A",
      "name": "standard"
    }
  }
}
```

The `vaultUri` matches Azure's, but `enableRbacAuthorization`, soft-delete retention and purge
protection weren't kept, and `enableSoftDelete` came back `false`.

**Secrets** need a token for `https://vault.azure.net` (`$VAULT_TOKEN`). Each `PUT` creates a new
version:

```http
PUT /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
Content-Type: application/json

{
  "value": "s3cr3t-v1",
  "contentType": "text/plain",
  "tags": {
    "app": "orders"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v1",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/d357f26726f941d98b1ebae69f5a7369",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "text/plain",
  "tags": {
    "app": "orders"
  }
}
```

```http
PUT /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
Content-Type: application/json

{
  "value": "s3cr3t-v2"
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

```http
GET /orders-kv-keyvault/secrets/db-password/versions?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "https://orders-kv.vault.azure.net/secrets/db-password/d357f26726f941d98b1ebae69f5a7369",
      "attributes": {
        "enabled": true,
        "created": 1796358580,
        "updated": 1796358580,
        "recoveryLevel": "Purgeable",
        "recoverableDays": 7
      },
      "contentType": "text/plain",
      "tags": {
        "app": "orders"
      }
    },
    {
      "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
      "attributes": {
        "enabled": true,
        "created": 1796358580,
        "updated": 1796358580,
        "recoveryLevel": "Purgeable",
        "recoverableDays": 7
      },
      "contentType": "",
      "tags": {}
    }
  ],
  "nextLink": null
}
```

The list never shows values:

```http
GET /orders-kv-keyvault/secrets?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "https://orders-kv.vault.azure.net/secrets/db-password",
      "attributes": {
        "enabled": true,
        "created": 1796358580,
        "updated": 1796358580,
        "recoveryLevel": "Purgeable",
        "recoverableDays": 7
      },
      "contentType": "",
      "tags": {}
    }
  ],
  "nextLink": null
}
```

**Soft delete and recover.** The secret is deleted, but stays recoverable until
`scheduledPurgeDate` (7 days later):

```http
DELETE /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {},
  "recoveryId": "https://orders-kv.vault.azure.net/deletedsecrets/db-password",
  "deletedDate": 1796358580,
  "scheduledPurgeDate": 1796963380
}
```

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "SecretNotFound",
    "message": "A secret with (name/id) db-password was not found in this key vault. If you recently deleted this secret, it may still be recoverable. For more information, see https://docs.microsoft.com/en-us/rest/api/keyvault/getsecret."
  }
}
```

```http
GET /orders-kv-keyvault/deletedsecrets?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "https://orders-kv.vault.azure.net/secrets/db-password",
      "attributes": {
        "enabled": true,
        "created": 1796358580,
        "updated": 1796358580,
        "recoveryLevel": "Purgeable",
        "recoverableDays": 7
      },
      "contentType": "",
      "tags": {},
      "recoveryId": "https://orders-kv.vault.azure.net/deletedsecrets/db-password",
      "deletedDate": 1796358580,
      "scheduledPurgeDate": 1796963380
    }
  ],
  "nextLink": null
}
```

```http
POST /orders-kv-keyvault/deletedsecrets/db-password/recover?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

**Keys never leave the vault.** The response has the public part (`n`, `e`) but no private
exponent `d`. You send a digest (here the base64url SHA-256 of `hello`) and the vault signs it:

```http
POST /orders-kv-keyvault/keys/signing/create?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
Content-Type: application/json

{
  "kty": "RSA",
  "key_size": 2048,
  "key_ops": [
    "sign",
    "verify"
  ]
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "key": {
    "kty": "RSA",
    "key_ops": [
      "sign",
      "verify"
    ],
    "n": "3OlnfntVhpkWNlX9X6pmQgAtn8cxA5lQlqj65_U7-nJi9pD4FK7ULxuTJyOtrssR1ZTl-6E5nxZVKwX65UdKH1_3KZT5xqvrxXVr2T5V2uYB9ir8Z0_i0lKO5vsffFH-jDiWvjrFMXqmH9aOgTgYpUI5xx_6AS8pUDwKpwpjmedcO1DtjC0TH0V074pzs6pZQikq5dX8Q87DDfuLp5GbRrYeygEZ49MLErLdAQXFZEEjbCCJpHqC8N1dfe-vfKXiUsCIpannjNYjrwQF437Lnn_pRCGft39Hb-Ht_AvbNyZnx6eC9KdrDTX42r0TspxtyJi48eNK4R1tRjRlEcWwiQ",
    "e": "AQAB",
    "key_size": 2048,
    "kid": "https://orders-kv.vault.azure.net/keys/signing/6aa848affd024d90986acdb736655f5e"
  },
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "tags": {}
}
```

```http
POST /orders-kv-keyvault/keys/signing/sign?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
Content-Type: application/json

{
  "alg": "RS256",
  "value": "LPJNul-wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ"
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "kid": "https://orders-kv.vault.azure.net/keys/signing/6aa848affd024d90986acdb736655f5e",
  "value": "qwj4aTQCffNdgFv3kfU1Scc1uj3D6PHi5yxv3wtZ9pyHS51THXC0ojy7Kn6qUMYrQBgnwbHd6dDM946uI0djw2mKlnT2KcX4mRqd8Euf3UvslcMul17FZlJLJyfZFKzYUgqKwMPRu1Cn6N4DPADJ0pI5ws9Dzjoia6NbZG5H5duIbjByAw_0IVQDobLB4-_lLWOoeyf_xMGS2xAyRDRBjiUo5C6d1QLzNYJ0Hj01Icz-can_7H1WXKqQa9TD6vxLLl1B511lUqFNpN1Z-zal61C-PZxPxU6xnxGpVZ1Qrdeh6Gb_YkVK9Urr2fdN47vA0z__gC_Xz_sd2vHy0z_QHg"
}
```

```http
POST /orders-kv-keyvault/keys/signing/verify?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $VAULT_TOKEN
Content-Type: application/json

{
  "alg": "RS256",
  "digest": "LPJNul-wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ",
  "value": "qwj4aTQCffNdgFv3kfU1Scc1uj3D6PHi5yxv3wtZ9pyHS51THXC0ojy7Kn6qUMYrQBgnwbHd6dDM946uI0djw2mKlnT2KcX4mRqd8Euf3UvslcMul17FZlJLJyfZFKzYUgqKwMPRu1Cn6N4DPADJ0pI5ws9Dzjoia6NbZG5H5duIbjByAw_0IVQDobLB4-_lLWOoeyf_xMGS2xAyRDRBjiUo5C6d1QLzNYJ0Hj01Icz-can_7H1WXKqQa9TD6vxLLl1B511lUqFNpN1Z-zal61C-PZxPxU6xnxGpVZ1Qrdeh6Gb_YkVK9Urr2fdN47vA0z__gC_Xz_sd2vHy0z_QHg"
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": true
}
```

**Authentication.** With no token, the vault answers `401` with a challenge:

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer authorization="https://login.microsoftonline.com/common", resource="https://vault.azure.net"
```

With a token for the wrong audience (`$ARM_TOKEN`, `aud: https://management.azure.com`), it
answers `200`:

```http
GET /orders-kv-keyvault/secrets/db-password?api-version=7.5 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": "s3cr3t-v2",
  "id": "https://orders-kv.vault.azure.net/secrets/db-password/49b524f673b844fbb3e19ac2a928d0bd",
  "attributes": {
    "enabled": true,
    "created": 1796358580,
    "updated": 1796358580,
    "recoveryLevel": "Purgeable",
    "recoverableDays": 7
  },
  "contentType": "",
  "tags": {}
}
```

The `401` challenge is how Azure SDKs learn which tenant and resource to get a token for, and
floci-az sends it. But any token is accepted after that: Azure would refuse a token for the wrong
audience, and would check the caller's Key Vault RBAC role or access policy.

---

## 7. AKS

AKS runs for real: each cluster is a `rancher/k3s` container.

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks?api-version=2024-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "identity": {
    "type": "SystemAssigned"
  },
  "properties": {
    "kubernetesVersion": "1.30",
    "dnsPrefix": "orders",
    "agentPoolProfiles": [
      {
        "name": "system",
        "count": 1,
        "vmSize": "Standard_D2s_v5",
        "mode": "System",
        "osType": "Linux"
      }
    ],
    "oidcIssuerProfile": {
      "enabled": true
    },
    "securityProfile": {
      "workloadIdentity": {
        "enabled": true
      }
    },
    "networkProfile": {
      "networkPlugin": "azure",
      "networkPluginMode": "overlay",
      "podCidr": "192.168.0.0/16"
    }
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks",
  "name": "orders-aks",
  "type": "Microsoft.ContainerService/managedClusters",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Creating",
    "kubernetesVersion": "1.30",
    "currentKubernetesVersion": "1.30",
    "dnsPrefix": "orders",
    "fqdn": "floci-az-aks-1b529e89:6443",
    "enableRBAC": true,
    "nodeResourceGroup": "MC_lab_orders-aks_westeurope",
    "agentPoolProfiles": [
      {
        "name": "system",
        "count": 1,
        "vmSize": "Standard_D2s_v5",
        "osType": "Linux",
        "mode": "System",
        "provisioningState": "Succeeded"
      }
    ]
  }
}
```

The script then polled `GET` every 3 s until `provisioningState` left `Creating`: 4 polls, 9 s.

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks?api-version=2024-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks",
  "name": "orders-aks",
  "type": "Microsoft.ContainerService/managedClusters",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded",
    "kubernetesVersion": "1.30",
    "currentKubernetesVersion": "1.30",
    "dnsPrefix": "orders",
    "fqdn": "floci-az-aks-1b529e89:6443",
    "enableRBAC": true,
    "nodeResourceGroup": "MC_lab_orders-aks_westeurope",
    "agentPoolProfiles": [
      {
        "name": "system",
        "count": 1,
        "vmSize": "Standard_D2s_v5",
        "osType": "Linux",
        "mode": "System",
        "provisioningState": "Succeeded"
      }
    ]
  }
}
```

```console
$ docker ps --filter name=floci-az --format 'table {{.Names}}\t{{.Image}}\t{{.Ports}}'
NAMES                   IMAGE                   PORTS
floci-az-aks-1b529e89   rancher/k3s:latest      0.0.0.0:6443->6443/tcp, [::]:6443->6443/tcp
floci-az-lab016         floci/floci-az:latest   127.0.0.1:4577->4577/tcp
```

**The kubeconfig** comes from `listClusterAdminCredential`, base64-encoded as in Azure:

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks/listClusterAdminCredential?api-version=2024-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "kubeconfigs": [
    {
      "value": "YXBpVmVyc2lvbjogdjEKY2x1c3RlcnM6Ci0gY2x1c3RlcjoKICAgIGNlcnRpZmljYXRlLWF1dGhvcml0eS1kYXRhOiBMUzB0TFMxQ1JVZEpUaUJEUlZKVVNVWkpRMEZVUlMwdExTMHRDazFKU1VKbFJFTkRRVkl5WjBGM1NVSkJaMGxDUVVSQlMwSm5aM0ZvYTJwUFVGRlJSRUZxUVdwTlUwVjNTSGRaUkZaUlVVUkVRbWh5VFROTmRHTXlWbmtLWkcxV2VVeFhUbWhSUkVVelQxUlplazVVWnpGUFZFbDNTR2hqVGsxcVdYaE5ha0V3VFVSUmVVOVVWWGxYYUdOT1RYcFplRTFxUVhoTlJGRjVUMVJWZVFwWGFrRnFUVk5GZDBoM1dVUldVVkZFUkVKb2NrMHpUWFJqTWxaNVpHMVdlVXhYVG1oUlJFVXpUMVJaZWs1VVp6RlBWRWwzVjFSQlZFSm5ZM0ZvYTJwUENsQlJTVUpDWjJkeGFHdHFUMUJSVFVKQ2QwNURRVUZUVGl0b05rMDFjRlF5VjBKMVVEbEVVMnhsVXlzeVdWSlVjVXhsV0dkTmNGZHdPQ3R0ZFhKQkwya0tZWE5wUkhVM2FIRXhaR0pVWTI1cVJrZHRValEyU2l0eWFXRklLMlZtVjFGMVMyOVllSGRvS3pKUWRsZHZNRWwzVVVSQlQwSm5UbFpJVVRoQ1FXWTRSUXBDUVUxRFFYRlJkMFIzV1VSV1VqQlVRVkZJTDBKQlZYZEJkMFZDTDNwQlpFSm5UbFpJVVRSRlJtZFJWWEJ6U2paUGVqZExPSGRDY2xsVlYzSkJRV3BOQ2poQ1ZVSkRaRTEzUTJkWlNVdHZXa2w2YWpCRlFYZEpSRk5SUVhkU1owbG9RVXBoVFRSR1VraHdhMUV2TVdsWFJHZFRhVXd4U2tJNE1rZDFNRmh4ZG04S04wOUxTMFF3WkdoMFNVWXpRV2xGUVd0b1ozZGtNVkJyTDJoVVlUTldRMDFHVFdWTlUzbE1kVU5YV2tGMU1uTnZiRFpVYlRadlJsSlNVVGc5Q2kwdExTMHRSVTVFSUVORlVsUkpSa2xEUVZSRkxTMHRMUzBLCiAgICBzZXJ2ZXI6IGh0dHBzOi8vZmxvY2ktYXotYWtzLTFiNTI5ZTg5OjY0NDMKICBuYW1lOiBkZWZhdWx0CmNvbnRleHRzOgotIGNvbnRleHQ6CiAgICBjbHVzdGVyOiBkZWZhdWx0CiAgICB1c2VyOiBkZWZhdWx0CiAgbmFtZTogZGVmYXVsdApjdXJyZW50LWNvbnRleHQ6IGRlZmF1bHQKa2luZDogQ29uZmlnCnVzZXJzOgotIG5hbWU6IGRlZmF1bHQKICB1c2VyOgogICAgY2xpZW50LWNlcnRpZmljYXRlLWRhdGE6IExTMHRMUzFDUlVkSlRpQkRSVkpVU1VaSlEwRlVSUzB0TFMwdENrMUpTVUpyVkVORFFWUmxaMEYzU1VKQlowbEpTRWN3WVdSRFprWTRjelIzUTJkWlNVdHZXa2w2YWpCRlFYZEpkMGw2UldoTlFqaEhRVEZWUlVGM2Qxa0tZWHBPZWt4WFRuTmhWMVoxWkVNeGFsbFZRWGhPZW1zeVRYcFZORTVVYTNsTlFqUllSRlJKTWsxVVNYZE9SRUV3VFdwck1VMXNiMWhFVkVrelRWUkpkd3BPUkVFd1RXcHJNVTFzYjNkTlJFVllUVUpWUjBFeFZVVkRhRTFQWXpOc2VtUkhWblJQYlRGb1l6TlNiR051VFhoR1ZFRlVRbWRPVmtKQlRWUkVTRTQxQ21NelVteGlWSEJvV2tjeGNHSnFRbHBOUWsxSFFubHhSMU5OTkRsQlowVkhRME54UjFOTk5EbEJkMFZJUVRCSlFVSkNjRVpyZEc5NldsTXhiRU5yYzJNS1RURlhZMVptY3pKeVpHbElNV0ppSzFGak9EVmFTbnB1VXpBclpDOXJkbVV4YjNKS2NrcHNVbGRpUTI5U05YRjNlREozUkROcVpXNTVTV0pSU1RCblJBcFVibkl3T0hSMWFsTkVRa2ROUVRSSFFURlZaRVIzUlVJdmQxRkZRWGRKUm05RVFWUkNaMDVXU0ZOVlJVUkVRVXRDWjJkeVFtZEZSa0pSWTBSQmFrRm1Da0puVGxaSVUwMUZSMFJCVjJkQ1ZGZGxhRWd4VkVRemVIRnNiM2RMY1RaNFdsSnpWMVZtT1VkUFZFRkxRbWRuY1docmFrOVFVVkZFUVdkT1NVRkVRa1lLUVdsRlFXaERjMUI1TUZJMVZuQnNNRGh1VVdSTFRreE5hbmxyUVhaNVNIWkxUSE4yTm5aeWNsSjJhMVZJTlVGRFNVWkdlQzlEYUhaVmNWUjRkMHN2WVFwV0wxZEtSSFJwTlU5SVZqRnNPVFpwWm14dmFVSk1OaTlwV0ZkNENpMHRMUzB0UlU1RUlFTkZVbFJKUmtsRFFWUkZMUzB0TFMwS0xTMHRMUzFDUlVkSlRpQkRSVkpVU1VaSlEwRlVSUzB0TFMwdENrMUpTVUprYWtORFFWSXlaMEYzU1VKQlowbENRVVJCUzBKblozRm9hMnBQVUZGUlJFRnFRV3BOVTBWM1NIZFpSRlpSVVVSRVFtaHlUVE5OZEZreWVIQUtXbGMxTUV4WFRtaFJSRVV6VDFSWmVrNVVaekZQVkVsM1NHaGpUazFxV1hoTmFrRXdUVVJSZVU5VVZYbFhhR05PVFhwWmVFMXFRWGhOUkZGNVQxUlZlUXBYYWtGcVRWTkZkMGgzV1VSV1VWRkVSRUpvY2swelRYUlpNbmh3V2xjMU1FeFhUbWhSUkVVelQxUlplazVVWnpGUFZFbDNWMVJCVkVKblkzRm9hMnBQQ2xCUlNVSkNaMmR4YUd0cVQxQlJUVUpDZDA1RFFVRlVhV1JTTjI5TWNXWlVkRVpoZEdaWGRVcHlVVXRUYzJGRmFXSllZbGhPYlVsUmRsWlJabTlMTkhZS0wwWkJkME5GUlVzdlMwOHJXV3RsYkVVd0sycE9VbGRxTkZCUmMwcFRXVmhEWkVveVlsTjJWV1ZvWkRodk1FbDNVVVJCVDBKblRsWklVVGhDUVdZNFJRcENRVTFEUVhGUmQwUjNXVVJXVWpCVVFWRklMMEpCVlhkQmQwVkNMM3BCWkVKblRsWklVVFJGUm1kUlZURnViMUk1VlhjNU9HRndZVTFEY1hWelYxVmlDa1pzU0M5U2FtdDNRMmRaU1V0dldrbDZhakJGUVhkSlJGSjNRWGRTUVVsblpWaDRLMUpPTkdaTmN6Vm9WMUl5ZFdkWlVqTjBRVXh5VGt4cFdYRllObVlLTXpreVQyYzJaRlppU2xGRFNVY3pNMWN5ZDFKdFlVWlhaV3R5UW14alozUlhOVTAwWW13eVpqUm5NallyTjNwV1IzcFdWblZyVTFFS0xTMHRMUzFGVGtRZ1EwVlNWRWxHU1VOQlZFVXRMUzB0TFFvPQogICAgY2xpZW50LWtleS1kYXRhOiBMUzB0TFMxQ1JVZEpUaUJGUXlCUVVrbFdRVlJGSUV0RldTMHRMUzB0Q2sxSVkwTkJVVVZGU1VWbWNtOXpMMUpZYXpCTldUZE5TMGg2T0haSFpERXlTSEJIVVVWdE0xcElWelpaUkhwMk16QnJNM1J2UVc5SFEwTnhSMU5OTkRrS1FYZEZTRzlWVVVSUlowRkZSMnRYVXpKcVRteE1WMVZMVTNoM2VsWmFlRllyZW1GME1rbG1WblIyTlVKNmVteHJiazlrVEZRMU15dFRPVGRYYVhOdGN3cHRWa1phYzB0b1NHMXlSRWhpUVZCbFRqWm1TV2gwUVdwVFFVNVBaWFpVZVRKM1BUMEtMUzB0TFMxRlRrUWdSVU1nVUZKSlZrRlVSU0JMUlZrdExTMHRMUW89Cg==",
      "name": "clusterAdmin"
    }
  ]
}
```

Decoded, it's k3s's own kubeconfig (cluster CA, admin client certificate and key) with the server
set to the container's name. From the host, replace it with `127.0.0.1:6443`:

```console
$ base64 -d <<< "<kubeconfigs[0].value>" > aks.kubeconfig
$ sed -i '' 's#server: https://[^ ]*#server: https://127.0.0.1:6443#' aks.kubeconfig
$ kubectl --kubeconfig aks.kubeconfig get nodes -o wide
NAME           STATUS   ROLES           AGE   VERSION        INTERNAL-IP   EXTERNAL-IP   OS-IMAGE           KERNEL-VERSION    CONTAINER-RUNTIME
751ffa1c6ef4   Ready    control-plane   33s   v1.34.1+k3s1   172.17.0.4    <none>        K3s v1.34.1+k3s1   7.0.14-linuxkit   containerd://2.1.4-k3s2
$ kubectl --kubeconfig aks.kubeconfig get pods -A
NAMESPACE     NAME                                      READY   STATUS    RESTARTS   AGE
kube-system   coredns-7896679cc-8t8nb                   1/1     Running   0          27s
kube-system   local-path-provisioner-578895bd58-5q9k7   1/1     Running   0          27s
kube-system   metrics-server-7b9c9c4b9c-hxfdf           0/1     Running   0          27s
```

**Scaling the node pool** changes only the ARM record; `kubectl` still shows 1 node:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks/agentPools/system?api-version=2024-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "count": 3,
    "vmSize": "Standard_D2s_v5",
    "mode": "System",
    "osType": "Linux"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ContainerService/managedClusters/orders-aks/agentPools/system",
  "name": "system",
  "type": "Microsoft.ContainerService/managedClusters/agentPools",
  "properties": {
    "count": 3,
    "vmSize": "Standard_D2s_v5",
    "osType": "Linux",
    "mode": "System",
    "provisioningState": "Succeeded"
  }
}
```

What's real and what isn't:

- **Real:** a working Kubernetes API, so manifests, Helm and controllers can be tested.
- **Not real:** the version (asked for 1.30, got k3s 1.34, while ARM reports
  `currentKubernetesVersion: 1.30`); OIDC issuer, Workload Identity, the cluster identity and the
  network profile were all dropped from the response; node count; Azure CNI (k3s uses flannel). The
  node resource group name (`MC_lab_orders-aks_westeurope`) follows Azure's pattern but nothing is
  created in it.

### How floci-az builds the cluster (source)

The cluster is made by `AksClusterManager`
(`src/main/java/io/floci/az/services/aks/AksClusterManager.java`). `startCluster` runs when the
`PUT …/managedClusters/{name}` arrives:

```java
@Inject
public AksClusterManager(ContainerBuilder containerBuilder,
                          ContainerLifecycleManager lifecycleManager,
                          ContainerDetector containerDetector,
                          PortAllocator portAllocator,
                          EmulatorConfig config) {
    this.containerBuilder = containerBuilder;
    this.lifecycleManager = lifecycleManager;
    this.containerDetector = containerDetector;
    this.portAllocator = portAllocator;
    this.config = config;
}

/**
 * Starts a k3s container for the given cluster. Sets containerId and endpoint on the cluster.
 * Status remains "Creating" until {@link #isReady} returns true and {@link #finalizeCluster} is called.
 */
public void startCluster(ManagedCluster cluster) {
    String image = config.services().aks().defaultImage();
    String containerName = containerName(cluster);

    LOG.infov("Starting k3s container for AKS cluster: {0} using image {1}", cluster.getName(), image);

    releaseHostPort(cluster.getContainerId());
    int hostPort = portAllocator.allocate(
            config.services().aks().apiServerBasePort(),
            config.services().aks().apiServerMaxPort());

    // Named volume for k3s data — prevents macOS APFS chmod(EINVAL) that crashes kine.
    // Created explicitly (not implicitly by the mount) so it carries the emulator labels.
    String volumeName = containerName;
    boolean volumeCreatedByThisStart = false;
    ContainerLifecycleManager.ContainerInfo info;
    try {
        // Everything after the allocation runs inside this block, so a failure in the
        // stale-container cleanup or the volume setup also gives the port back.
        lifecycleManager.removeIfExists(containerName);
        volumeCreatedByThisStart = !lifecycleManager.volumeExists(volumeName);
        lifecycleManager.ensureVolume(volumeName);
        ContainerSpec spec = containerBuilder.newContainer(image)
                .withName(containerName)
                .withLabels(ContainerStorageHelper.resourceIdentityLabels("aks", cluster.getName(),
                        cluster.getSubscriptionId(), cluster.getResourceGroup(), cluster.getLocation()))
                .withCmd(k3sServerArgs())
                .withEnv("K3S_KUBECONFIG_MODE", "644")
                .withPortBinding(K3S_API_SERVER_PORT, hostPort)
                .withNamedVolume(volumeName, "/var/lib/rancher/k3s")
                .withDockerNetwork(config.services().dockerNetwork())
                .withPrivileged(true)
                .withLogRotation()
                .build();
        info = lifecycleManager.createAndStart(spec);
    }
    … (on failure: remove the volume if this start created it, release the port, rethrow)
```

What each step does, and where it showed up in the lab:

| Step | Code | Value (defaults, `application.yml`) | Seen in the lab |
|---|---|---|---|
| Image | `config.services().aks().defaultImage()` | `rancher/k3s:latest` | k3s **v1.34.1**, whatever `kubernetesVersion` the request asked for (1.30) |
| Container name | `containerName(cluster)` = `"aks-" + cluster.getInstanceId()`, prefixed | — | `floci-az-aks-1b529e89` |
| API server host port | `portAllocator.allocate(apiServerBasePort, apiServerMaxPort)` | a free port in **6443–7443** | `0.0.0.0:6443->6443/tcp` (the first free one) |
| k3s data | a **named volume** at `/var/lib/rancher/k3s` | named like the container | kept across restarts of the container; avoids a macOS APFS `chmod` error that crashes k3s's datastore (kine) |
| Labels | `resourceIdentityLabels("aks", name, subscription, resource group, location)` | — | lets the emulator find its containers again |
| Command | `k3sServerArgs()` | `server --disable=traefik --tls-san=localhost` (+ the Docker host's address, if published) | **Traefik is off, ServiceLB is on**: that's why `type: LoadBalancer` got the `svclb-…` Pod in the NodePort lab |
| Kubeconfig file mode | `K3S_KUBECONFIG_MODE=644` | — | lets the emulator read `/etc/rancher/k3s/k3s.yaml` |
| Network | `withDockerNetwork(…)` | the emulator's Docker network | the node got `172.17.0.4`, next to floci-az at `172.17.0.3` |
| Privileged | `withPrivileged(true)` | — | k3s needs it for iptables, mounts and containerd inside the container |

One container is one node, so the requested `agentPoolProfiles[].count` and `vmSize` only exist in
the ARM record. That's why scaling the pool to 3 changed nothing in `kubectl get nodes`.

**After the container starts** (the rest of `startCluster`, then `isReady` and `finalizeCluster`):

```java
// startCluster: which address the kubeconfig will point at
if (lifecycleManager.publishedEndpoints()) {
    cluster.setEndpoint("https://" + lifecycleManager.daemonHost() + ":" + hostPort);
} else if (containerDetector.isRunningInContainer()) {          // floci-az itself runs in Docker (this lab)
    cluster.setEndpoint("https://" + containerName + ":" + K3S_API_SERVER_PORT);
} else {
    cluster.setEndpoint("https://localhost:" + hostPort);
}
cluster.setFqdn(cluster.getEndpoint().replace("https://", ""));   // → "floci-az-aks-1b529e89:6443"

// isReady: polled while provisioningState is "Creating"
String livezUrl = endpoint + "/livez";                            // k3s's API server liveness endpoint

// finalizeCluster: the kubeconfig that listClusterAdminCredential returns
String kubeconfigYaml = execInContainer(containerId, new String[]{"cat", "/etc/rancher/k3s/k3s.yaml"});
String rewritten = kubeconfigYaml.replaceAll("server: https://[^\\n]+", "server: " + publicEndpoint);
cluster.setKubeconfig(Base64.getEncoder().encodeToString(rewritten.getBytes(StandardCharsets.UTF_8)));
```

- **The endpoint explains the `sed` in the lab.** floci-az runs in a container, so it points the
  kubeconfig at the container name (`https://floci-az-aks-1b529e89:6443`), which only resolves on
  the Docker network. From the Mac, the published port is used instead: `127.0.0.1:6443`.
- **`provisioningState` stays `Creating`** until `/livez` answers; then `finalizeCluster` reads
  k3s's own kubeconfig, rewrites its `server:` line, and stores it base64-encoded. That's exactly
  what `listClusterAdminCredential` returned (`.kubeconfigs[0].value`, decoded with `base64 -d`).
- **Everything else in the request is stored, not applied:** the OIDC issuer, Workload Identity,
  the network profile and the cluster identity never reach `startCluster`, so k3s runs with its
  defaults (flannel, its NetworkPolicy controller, ServiceLB).

### Where the cluster's routes come from

None of the routes come from floci-az's code: it only picks the Docker network, publishes port
6443 and starts k3s (the `route` matches in its AKS code are `ServiceRoutes`, its HTTP request
routing). They come from **Docker** (the node's outside network) and from **k3s's bundled flannel
and CNI plugins** (the Pod network). `ip -d route` shows `proto`, who added each route:

*The node's routes:*

```console
$ docker exec floci-az-aks-1b529e89 ip -d route
unicast default via 172.17.0.1 dev eth0 proto boot scope global
unicast 10.42.0.0/24 dev cni0 proto kernel scope link src 10.42.0.1
unicast 172.17.0.0/16 dev eth0 proto kernel scope link src 172.17.0.4
```

| Route | Who caused it | How |
|---|---|---|
| `default via 172.17.0.1 dev eth0` | **Docker** | the container joined Docker's `bridge` network (`withDockerNetwork`); Docker gave `eth0` its address and a default route to the bridge's gateway. `proto boot` marks a route added by a program, not by the kernel |
| `172.17.0.0/16 dev eth0` | **the kernel**, triggered by Docker | `proto kernel`: adding an address with a prefix (`172.17.0.4/16`) makes the kernel add the matching connected route |
| `10.42.0.0/24 dev cni0` | **the kernel**, triggered by **k3s** | k3s's embedded flannel leased this node `10.42.0.1/24` (from the default cluster CIDR `10.42.0.0/16`); the CNI bridge plugin gave `cni0` that address on the first Pod |

```console
$ docker exec floci-az-aks-1b529e89 cat /run/flannel/subnet.env
FLANNEL_NETWORK=10.42.0.0/16
FLANNEL_SUBNET=10.42.0.1/24
FLANNEL_MTU=65485
FLANNEL_IPMASQ=true
$ docker exec floci-az-aks-1b529e89 ip -d link show flannel.1
12: flannel.1: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 65485 qdisc noqueue state UNKNOWN mode DEFAULT group default
    link/ether 76:43:1d:50:52:21 brd ff:ff:ff:ff:ff:ff promiscuity 0 allmulti 0 minmtu 68 maxmtu 65535
    vxlan id 1 local 172.17.0.4 dev eth0 srcport 0 0 dstport 8472 ttl auto ageing 300 ...
```

`flannel.1` (VXLAN id 1, UDP 8472, over `eth0`) has no routes: flannel adds one per **other**
node, and this cluster has one node. With a second node it would add
`10.42.1.0/24 via 10.42.1.0 dev flannel.1 onlink`, plus ARP and FDB entries mapping `10.42.1.0` to
that node's real IP (from flannel's docs).

*The Pod's routes,* from inside a `busybox` Pod (`10.42.0.5`):

```console
$ kubectl exec rt -- ip route
default via 10.42.0.1 dev eth0
10.42.0.0/24 dev eth0 scope link  src 10.42.0.5
10.42.0.0/16 via 10.42.0.1 dev eth0
```

| Route | Added by |
|---|---|
| `default via 10.42.0.1` | the CNI bridge plugin (`"isDefaultGateway": true`) |
| `10.42.0.0/24 dev eth0` | the kernel (the Pod's /24 address) |
| `10.42.0.0/16 via 10.42.0.1` | flannel's CNI plugin: the whole cluster's Pod range |

These make `10.42.0.1` (`cni0`) the Pod's gateway, the address kube-proxy's MASQUERADE used in the
NodePort lab ([kubernetes-services.md](kubernetes-services.md#a-nodeport-packet-rule-by-rule-and-hook-by-hook-lab-k3s), part 10).

| Source | What it created |
|---|---|
| **floci-az's code** | nothing in the routing tables |
| **Docker** | `eth0`, `172.17.0.4/16`, the default route via `172.17.0.1` |
| **k3s (Rancher)**: embedded flannel, bundled CNI plugins | `cni0` and `10.42.0.0/24`, `flannel.1`, every Pod's `eth0` and routes, and routes to other nodes when there are some |
| **the kernel** | every `proto kernel` route, automatically, when an address is added |
| **kube-proxy** | no routes, only iptables rules (in IPVS mode it would add Service IPs to `kube-ipvs0`) |

The published port (`0.0.0.0:6443->6443` on the Mac) is handled by Docker Desktop on its VM, not
inside the node, so it adds nothing to the node's tables.

### k3s vs upstream Kubernetes

k3s is Kubernetes. It is a CNCF-certified Kubernetes distribution made by Rancher (now part of
SUSE). It runs the same API server, scheduler, controllers, kubelet and kube-proxy, and passes the
same conformance tests. Your manifests, `kubectl` and Helm charts work the same way. What differs is
how it is packaged and which parts it bundles or leaves out.

"k8s" usually means upstream Kubernetes, put together by you (often with `kubeadm`) or by a cloud
provider (AKS, EKS, GKE). Rancher the company is not the same as Rancher the product, a web UI for
managing many clusters. k3s doesn't need that product; `rancher/k3s` only says who publishes the
image.

| | Upstream (e.g. kubeadm) | k3s |
|---|---|---|
| **Packaging** | Separate binaries and static Pods: kube-apiserver, kube-controller-manager, kube-scheduler, etcd, plus the kubelet installed on the host | One binary (`/bin/k3s`, about 190 MB in v1.34.1+k3s1 because it carries containerd, runc and the CNI plugins); `k3s server` runs the whole control plane, kubelet and kube-proxy in one process; `k3s agent` runs a worker |
| **Datastore** | etcd | SQLite through **kine** by default; embedded etcd for HA; or an external MySQL, Postgres or etcd |
| **Container runtime** | You install one (containerd, CRI-O) | containerd built in (started by k3s as a child process) |
| **CNI** | You pick and install one (Calico, Cilium…) | flannel built in (the `cni0`, `10.42.0.0/16` and `flannel.1` above) |
| **LoadBalancer Services** | Stay `<pending>` unless a cloud controller or MetalLB handles them | **ServiceLB** (klipper-lb) built in: the `svclb-*` Pods from the LoadBalancer lab |
| **Ingress** | You install one | Traefik built in (floci-az turns it off with `--disable=traefik`) |
| **Add-ons included** | kubeadm installs CoreDNS and kube-proxy; everything else is yours to add | CoreDNS, metrics-server, local-path storage provisioner, a network-policy controller (kube-router's), a Helm controller (`HelmChart` CRD), and auto-deploy of every manifest in `/var/lib/rancher/k3s/server/manifests` |
| **Removed** | Nothing | In-tree cloud providers and storage drivers, plus alpha and legacy features (use external CSI drivers or cloud controllers instead) |
| **Install** | Several steps: prerequisites, `kubeadm init` and `join`, then a CNI | `curl -sfL https://get.k3s.io \| sh -`; a node joins with a token |
| **Footprint** | Control plane needs about 2 GB+ of RAM | Runs in about 512 MB; ARM builds available (a Raspberry Pi works) |
| **Certificates** | You manage them with `kubeadm certs` | Created and renewed automatically |

**Seen on the floci-az node (lab, v1.34.1+k3s1):**

```text
$ ps -o pid,args                     # inside the k3s container
    1 /bin/k3s init
   54 {exe} k3s server               ← API server, scheduler, controllers, kubelet, kube-proxy, flannel: one process (RSS ~512 MB)
   75 containerd                     ← started by k3s
  739 local-path-provisioner ...     ← bundled add-ons run as ordinary Pods
  846 /coredns -conf /etc/coredns/Corefile
  948 /metrics-server ...

$ ls /var/lib/rancher/k3s/server/db/
etcd  state.db  state.db-shm  state.db-wal     ← state.db is the SQLite file kine serves
                                                  (etcd/ holds only a name file; no etcd runs)
$ ls /var/lib/rancher/k3s/server/manifests/
ccm.yaml  coredns.yaml  local-storage.yaml  metrics-server  rolebindings.yaml  runtimes.yaml
                                               ← no traefik.yaml: disabled by floci-az's flag

$ kubectl get pods -n kube-system
coredns-...  local-path-provisioner-...  metrics-server-...  svclb-web-...
                                               ← no kube-apiserver, kube-proxy or etcd Pods

$ kubectl get crd | grep helm
helmchartconfigs.helm.cattle.io
helmcharts.helm.cattle.io
```

The kube-proxy rules we traced in [kubernetes-services.md](kubernetes-services.md) (`KUBE-SERVICES`,
`KUBE-NODEPORTS`, `KUBE-EXT`, `KUBE-MARK-MASQ`) are the upstream ones: k3s runs the upstream
kube-proxy code inside its process.

**Why pick k3s:**

- **Local labs and development:** one container gives you a real cluster in seconds. That's why
  floci-az uses it for "AKS", and why k3d (k3s in Docker) is popular.
- **CI:** start a real cluster for each test job and throw it away afterwards.
- **Edge and IoT:** small or ARM machines, often single-node, sometimes with poor connectivity.
- **Small self-hosted clusters:** LB, ingress, storage and DNS come in the box, so there's less to
  install and keep up to date.
- **HA without a separate etcd cluster:** three servers with embedded etcd, or an external database
  you already run.

**Why not:**

- **Managed cloud:** on AKS, EKS or GKE you aren't choosing a distribution; the provider runs
  upstream Kubernetes for you.
- **Bundled defaults may not fit:** flannel lacks Cilium's or Calico's features, Traefik may not be
  the ingress you want, and ServiceLB only publishes node ports on the node IPs. Each can be turned
  off (`--disable=traefik,servicelb`, `--flannel-backend=none`), but then you're gradually rebuilding
  upstream Kubernetes yourself.
- **SQLite is single-server only:** for HA you need embedded etcd or an external database.
- **Versions come together:** the bundled components upgrade with each k3s release, not separately.
- **Large production or enterprise use:** many choose **RKE2**, Rancher's other distribution. It
  packages things the same way but stays closer to upstream and is hardened (CIS profile, FIPS,
  etcd by default).

---

## 8. Container Apps

An **environment** is the shared boundary (in Azure: a VNet, a log workspace, a Kubernetes cluster
you don't see). **Apps** run in it, and every change to an app's template creates a new
**revision**.

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {}
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded",
    "defaultDomain": "orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
    "staticIp": "127.0.0.1",
    "zoneRedundant": false
  },
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
  "name": "orders-env",
  "type": "Microsoft.App/managedEnvironments"
}
```

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "environmentId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
    "configuration": {
      "activeRevisionsMode": "Single",
      "secrets": [
        {
          "name": "api-key",
          "value": "local-secret"
        }
      ],
      "ingress": {
        "external": true,
        "targetPort": 80
      }
    },
    "template": {
      "revisionSuffix": "v1",
      "containers": [
        {
          "name": "web",
          "image": "traefik/whoami:v1.10",
          "env": [
            {
              "name": "API_KEY",
              "secretRef": "api-key"
            }
          ]
        }
      ],
      "scale": {
        "minReplicas": 1,
        "maxReplicas": 3
      }
    }
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "location": "westeurope",
  "properties": {
    "environmentId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
    "configuration": {
      "activeRevisionsMode": "Single",
      "secrets": [
        {
          "name": "api-key"
        }
      ],
      "ingress": {
        "external": true,
        "targetPort": 80,
        "fqdn": "orders-web.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io"
      }
    },
    "template": {
      "revisionSuffix": "v1",
      "containers": [
        {
          "name": "web",
          "image": "traefik/whoami:v1.10",
          "env": [
            {
              "name": "API_KEY",
              "secretRef": "api-key"
            }
          ]
        }
      ],
      "scale": {
        "minReplicas": 1,
        "maxReplicas": 3
      }
    },
    "provisioningState": "Succeeded",
    "runningStatus": "Running",
    "customDomainVerificationId": "47c18ac",
    "latestRevisionName": "orders-web--v1",
    "latestRevisionFqdn": "orders-web--v1.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
    "latestReadyRevisionName": "orders-web--v1",
    "outboundIpAddresses": [
      "127.0.0.1"
    ]
  },
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web",
  "name": "orders-web",
  "type": "Microsoft.App/containerApps"
}
```

**A new revision.** The same PUT with `revisionSuffix: v2`. In `Single` mode the new revision takes
all traffic and the old one stops:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "environmentId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
    "configuration": {
      "activeRevisionsMode": "Single",
      "secrets": [
        {
          "name": "api-key",
          "value": "local-secret"
        }
      ],
      "ingress": {
        "external": true,
        "targetPort": 80
      }
    },
    "template": {
      "revisionSuffix": "v2",
      "containers": [
        {
          "name": "web",
          "image": "traefik/whoami:v1.10",
          "env": [
            {
              "name": "API_KEY",
              "secretRef": "api-key"
            }
          ]
        }
      ],
      "scale": {
        "minReplicas": 1,
        "maxReplicas": 3
      }
    }
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "location": "westeurope",
  "properties": {
    "environmentId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
    "configuration": {
      "activeRevisionsMode": "Single",
      "secrets": [
        {
          "name": "api-key"
        }
      ],
      "ingress": {
        "external": true,
        "targetPort": 80,
        "fqdn": "orders-web.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io"
      }
    },
    "template": {
      "revisionSuffix": "v2",
      "containers": [
        {
          "name": "web",
          "image": "traefik/whoami:v1.10",
          "env": [
            {
              "name": "API_KEY",
              "secretRef": "api-key"
            }
          ]
        }
      ],
      "scale": {
        "minReplicas": 1,
        "maxReplicas": 3
      }
    },
    "provisioningState": "Succeeded",
    "runningStatus": "Running",
    "customDomainVerificationId": "47c18ac",
    "latestRevisionName": "orders-web--v2",
    "latestRevisionFqdn": "orders-web--v2.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
    "latestReadyRevisionName": "orders-web--v2",
    "outboundIpAddresses": [
      "127.0.0.1"
    ]
  },
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web",
  "name": "orders-web",
  "type": "Microsoft.App/containerApps"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web/revisions?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (77 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web/revisions/orders-web--v1",
      "name": "orders-web--v1",
      "type": "Microsoft.App/containerApps/revisions",
      "properties": {
        "active": false,
        "createdTime": "2026-12-04T04:30:54.864938836Z",
        "lastActiveTime": "2026-12-04T04:30:54.869205836Z",
        "fqdn": "orders-web--v1.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
        "healthState": "None",
        "provisioningState": "Provisioned",
        "runningState": "Stopped",
        "replicas": 0,
        "trafficWeight": 0,
        "template": {
          "revisionSuffix": "v1",
          "containers": [
            {
              "name": "web",
              "image": "traefik/whoami:v1.10",
              "env": [
                {
                  "name": "API_KEY",
                  "secretRef": "api-key"
                }
              ]
            }
          ],
          "scale": {
            "minReplicas": 1,
            "maxReplicas": 3
          }
        }
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web/revisions/orders-web--v2",
      "name": "orders-web--v2",
      "type": "Microsoft.App/containerApps/revisions",
      "properties": {
        "active": true,
        "createdTime": "2026-12-04T04:30:54.869098711Z",
        "fqdn": "orders-web--v2.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
        "healthState": "Healthy",
        "provisioningState": "Provisioned",
        "runningState": "Running",
        "replicas": 1,
        "trafficWeight": 100,
        "template": {
          "revisionSuffix": "v2",
          "containers": [
            {
              "name": "web",
              "image": "traefik/whoami:v1.10",
              "env": [
                {
                  "name": "API_KEY",
                  "secretRef": "api-key"
                }
              ]
            }
          ],
          "scale": {
            "minReplicas": 1,
            "maxReplicas": 3
          }
        }
      }
    }
  ]
}
```

</details>

(`Multiple` mode keeps several revisions active, with `trafficWeight` for blue/green or canary.)

**Secrets** are never returned by GET (only their names), only by `listSecrets`:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "location": "westeurope",
  "properties": {
    "environmentId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/managedEnvironments/orders-env",
    "configuration": {
      "activeRevisionsMode": "Single",
      "secrets": [
        {
          "name": "api-key"
        }
      ],
      "ingress": {
        "external": true,
        "targetPort": 80,
        "fqdn": "orders-web.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io"
      }
    },
    "template": {
      "revisionSuffix": "v2",
      "containers": [
        {
          "name": "web",
          "image": "traefik/whoami:v1.10",
          "env": [
            {
              "name": "API_KEY",
              "secretRef": "api-key"
            }
          ]
        }
      ],
      "scale": {
        "minReplicas": 1,
        "maxReplicas": 3
      }
    },
    "provisioningState": "Succeeded",
    "runningStatus": "Running",
    "customDomainVerificationId": "47c18ac",
    "latestRevisionName": "orders-web--v2",
    "latestRevisionFqdn": "orders-web--v2.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io",
    "latestReadyRevisionName": "orders-web--v2",
    "outboundIpAddresses": [
      "127.0.0.1"
    ]
  },
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web",
  "name": "orders-web",
  "type": "Microsoft.App/containerApps"
}
```

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.App/containerApps/orders-web/listSecrets?api-version=2025-07-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": [
    {
      "name": "api-key",
      "value": "local-secret"
    }
  ]
}
```

**In the default mocked mode there are no containers and no ingress.** `Running` above is only ARM
state. A request to the app's FQDN, sent to the emulator with that `Host` header:

```http
GET / HTTP/1.1
Host: orders-web.orders-env.eb0bd814589a32ab929623cbba67178f.azurecontainerapps.io
```

```http
HTTP/1.1 503 Service Unavailable
Content-Type: application/json

{
  "error": {
    "code": "ContainerAppMocked",
    "message": "Container App is configured in mocked mode; ingress data plane is unavailable."
  }
}
```

With `FLOCI_AZ_SERVICES_CONTAINER_APPS_MOCKED=false`, each replica runs as a container and floci-az
routes requests by `Host` header (not tested here: it needs the emulator restarted).

---

## 9. ARM templates

A template with parameters, variables, a `copy` loop, `dependsOn`, `uniqueString()` and
`reference()` outputs. It is sent inline, in the deployment's `properties.template`.

**Validate** first. The response lists the parameters with their resolved values and the
resources it would create:

<details><summary>Request (104 lines)</summary>

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1/validate?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "mode": "Incremental",
    "template": {
      "$schema": "https://schema.management.azure.com/schemas/2019-04-01/deploymentTemplate.json#",
      "contentVersion": "1.0.0.0",
      "parameters": {
        "prefix": {
          "type": "string",
          "defaultValue": "pay"
        },
        "location": {
          "type": "string",
          "defaultValue": "[resourceGroup().location]"
        },
        "subnets": {
          "type": "array",
          "defaultValue": [
            "app",
            "data"
          ]
        }
      },
      "variables": {
        "vnetName": "[concat(parameters('prefix'), '-vnet')]",
        "idName": "[concat(parameters('prefix'), '-id')]"
      },
      "resources": [
        {
          "type": "Microsoft.Network/virtualNetworks",
          "apiVersion": "2024-05-01",
          "name": "[variables('vnetName')]",
          "location": "[parameters('location')]",
          "properties": {
            "addressSpace": {
              "addressPrefixes": [
                "10.20.0.0/16"
              ]
            },
            "copy": [
              {
                "name": "subnets",
                "count": "[length(parameters('subnets'))]",
                "input": {
                  "name": "[parameters('subnets')[copyIndex('subnets')]]",
                  "properties": {
                    "addressPrefix": "[concat('10.20.', copyIndex('subnets', 1), '.0/24')]"
                  }
                }
              }
            ]
          }
        },
        {
          "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "apiVersion": "2023-01-31",
          "name": "[variables('idName')]",
          "location": "[parameters('location')]"
        },
        {
          "type": "Microsoft.KeyVault/vaults",
          "apiVersion": "2023-07-01",
          "name": "[concat(parameters('prefix'), '-kv-', uniqueString(resourceGroup().id))]",
          "location": "[parameters('location')]",
          "dependsOn": [
            "[resourceId('Microsoft.ManagedIdentity/userAssignedIdentities', variables('idName'))]"
          ],
          "properties": {
            "tenantId": "[subscription().tenantId]",
            "sku": {
              "family": "A",
              "name": "standard"
            }
          }
        }
      ],
      "outputs": {
        "vnetId": {
          "type": "string",
          "value": "[resourceId('Microsoft.Network/virtualNetworks', variables('vnetName'))]"
        },
        "principalId": {
          "type": "string",
          "value": "[reference(resourceId('Microsoft.ManagedIdentity/userAssignedIdentities', variables('idName'))).principalId]"
        },
        "subnetCount": {
          "type": "int",
          "value": "[length(reference(variables('vnetName')).subnets)]"
        }
      }
    },
    "parameters": {
      "prefix": {
        "value": "pay"
      }
    }
  }
}
```

</details>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1",
  "name": "pay-1",
  "type": "Microsoft.Resources/deployments",
  "properties": {
    "templateHash": "11143244364366029375",
    "parameters": {
      "prefix": {
        "type": "String",
        "value": "pay"
      },
      "location": {
        "type": "String",
        "value": "westeurope"
      },
      "subnets": {
        "type": "Array",
        "value": [
          "app",
          "data"
        ]
      }
    },
    "mode": "Incremental",
    "provisioningState": "Succeeded",
    "timestamp": "2026-12-04T04:31:08.349306426Z",
    "duration": "PT0S",
    "correlationId": "fbc88f66-fd64-432f-9f72-985343e11ef1",
    "validatedResources": [
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet"
      },
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id"
      },
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux"
      }
    ]
  }
}
```

**What-If:** what would change, before deploying:

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1/whatIf?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

<the same JSON body as the `POST …/pay-1/validate` request above>
```

<details><summary>Response (73 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "Succeeded",
  "properties": {
    "correlationId": "4c669376-83c5-4fd0-b4b6-8e8f193458c1",
    "changes": [
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
        "changeType": "Create",
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
          "name": "pay-vnet",
          "type": "Microsoft.Network/virtualNetworks",
          "apiVersion": "2024-05-01",
          "location": "westeurope",
          "properties": {
            "addressSpace": {
              "addressPrefixes": [
                "10.20.0.0/16"
              ]
            },
            "subnets": [
              {
                "name": "app",
                "properties": {
                  "addressPrefix": "10.20.1.0/24"
                }
              },
              {
                "name": "data",
                "properties": {
                  "addressPrefix": "10.20.2.0/24"
                }
              }
            ]
          }
        }
      },
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
        "changeType": "Create",
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
          "name": "pay-id",
          "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "apiVersion": "2023-01-31",
          "location": "westeurope"
        }
      },
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
        "changeType": "Create",
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
          "name": "pay-kv-wq6hmixbuy3ux",
          "type": "Microsoft.KeyVault/vaults",
          "apiVersion": "2023-07-01",
          "location": "westeurope",
          "properties": {
            "tenantId": "00000000-0000-0000-0000-000000000002",
            "sku": {
              "family": "A",
              "name": "standard"
            }
          }
        }
      }
    ]
  }
}
```

</details>

**Deploy.** `201` with an `Azure-AsyncOperation` URL to poll:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

<the same JSON body as the `POST …/pay-1/validate` request above>
```

```http
HTTP/1.1 201 Created
Azure-AsyncOperation: http://127.0.0.1:4577/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operationStatuses/91911119488294506312?api-version=2024-03-01
Content-Type: application/json
Retry-After: 1

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1",
  "name": "pay-1",
  "type": "Microsoft.Resources/deployments",
  "properties": {
    "templateHash": "11143244364366029375",
    "mode": "Incremental",
    "provisioningState": "Accepted",
    "timestamp": "2026-12-04T04:31:08.356811801Z",
    "duration": "PT0S",
    "correlationId": "e15e7e5f-4895-48b1-979c-4730da5b42fa",
    "providers": [],
    "dependencies": []
  }
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operationStatuses/91911119488294506312?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "Succeeded"
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (99 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1",
  "name": "pay-1",
  "type": "Microsoft.Resources/deployments",
  "properties": {
    "templateHash": "11143244364366029375",
    "parameters": {
      "prefix": {
        "type": "String",
        "value": "pay"
      },
      "location": {
        "type": "String",
        "value": "westeurope"
      },
      "subnets": {
        "type": "Array",
        "value": [
          "app",
          "data"
        ]
      }
    },
    "mode": "Incremental",
    "provisioningState": "Succeeded",
    "timestamp": "2026-12-04T04:31:08.359690384Z",
    "duration": "PT0.002429375S",
    "correlationId": "e15e7e5f-4895-48b1-979c-4730da5b42fa",
    "providers": [
      {
        "namespace": "Microsoft.Network",
        "resourceTypes": [
          {
            "resourceType": "virtualNetworks"
          }
        ]
      },
      {
        "namespace": "Microsoft.ManagedIdentity",
        "resourceTypes": [
          {
            "resourceType": "userAssignedIdentities"
          }
        ]
      },
      {
        "namespace": "Microsoft.KeyVault",
        "resourceTypes": [
          {
            "resourceType": "vaults"
          }
        ]
      }
    ],
    "dependencies": [
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
        "resourceType": "Microsoft.KeyVault/vaults",
        "resourceName": "pay-kv-wq6hmixbuy3ux",
        "dependsOn": [
          {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
            "resourceType": "Microsoft.ManagedIdentity/userAssignedIdentities",
            "resourceName": "pay-id"
          }
        ]
      }
    ],
    "outputs": {
      "vnetId": {
        "type": "string",
        "value": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet"
      },
      "principalId": {
        "type": "string",
        "value": "cc32486d-a92c-4518-a474-e4b1223fbb67"
      },
      "subnetCount": {
        "type": "int",
        "value": 2
      }
    },
    "outputResources": [
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet"
      },
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id"
      },
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux"
      }
    ]
  }
}
```

</details>

`reference()` read the created identity (`principalId`) and the VNet (2 subnets). The operations
ran in `dependsOn` order, the vault after the identity:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1/operations?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (74 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operations/F95C9B3C5698B649",
      "operationId": "F95C9B3C5698B649",
      "properties": {
        "provisioningOperation": "Create",
        "provisioningState": "Succeeded",
        "timestamp": "2026-12-04T04:31:08.357953468Z",
        "duration": "PT0.000643709S",
        "trackingId": "9130e5d4-26d9-46b6-a617-a90bcdb8c4e1",
        "statusCode": "OK",
        "targetResource": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
          "resourceType": "Microsoft.Network/virtualNetworks",
          "resourceName": "pay-vnet",
          "apiVersion": "2024-05-01"
        }
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operations/F32BD0004781249D",
      "operationId": "F32BD0004781249D",
      "properties": {
        "provisioningOperation": "Create",
        "provisioningState": "Succeeded",
        "timestamp": "2026-12-04T04:31:08.358379968Z",
        "duration": "PT0.000405834S",
        "trackingId": "129ebb05-3dec-4b01-8eb5-3e62b0dd419e",
        "statusCode": "Created",
        "targetResource": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
          "resourceType": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "resourceName": "pay-id",
          "apiVersion": "2023-01-31"
        }
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operations/0D63976F3F1F065A",
      "operationId": "0D63976F3F1F065A",
      "properties": {
        "provisioningOperation": "Create",
        "provisioningState": "Succeeded",
        "timestamp": "2026-12-04T04:31:08.358948926Z",
        "duration": "PT0.000561583S",
        "trackingId": "6e981f64-a285-4016-a32f-d03b7fc49eb8",
        "statusCode": "OK",
        "targetResource": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
          "resourceType": "Microsoft.KeyVault/vaults",
          "resourceName": "pay-kv-wq6hmixbuy3ux",
          "apiVersion": "2023-07-01"
        }
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/pay-1/operations/501CE53B6FE0293C",
      "operationId": "501CE53B6FE0293C",
      "properties": {
        "provisioningOperation": "EvaluateDeploymentOutput",
        "provisioningState": "Succeeded",
        "timestamp": "2026-12-04T04:31:08.359525676Z",
        "duration": "PT0.00057375S",
        "trackingId": "10458554-70b3-484a-8edf-231b02e6ad8f",
        "statusCode": "OK"
      }
    }
  ]
}
```

</details>

The `copy` loop's subnets:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
  "name": "pay-vnet",
  "type": "Microsoft.Network/virtualNetworks",
  "location": "westeurope",
  "properties": {
    "addressSpace": {
      "addressPrefixes": [
        "10.20.0.0/16"
      ]
    },
    "subnets": [
      {
        "name": "app",
        "properties": {
          "addressPrefix": "10.20.1.0/24",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/app"
      },
      {
        "name": "data",
        "properties": {
          "addressPrefix": "10.20.2.0/24",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/data"
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

**What-If after deploying** should say `NoChange` for everything. The identity and the vault do,
but the VNet is `Modify`: the stored subnets carry an `id` and a `provisioningState` that the
template's don't, and What-If compares them as they are:

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/pay-1/whatIf?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

<the same JSON body as the `POST …/pay-1/validate` request above>
```

<details><summary>Response (188 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "Succeeded",
  "properties": {
    "correlationId": "b4b1bab0-2f1b-487f-bea9-31afc151e464",
    "changes": [
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
        "changeType": "Modify",
        "before": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
          "name": "pay-vnet",
          "type": "Microsoft.Network/virtualNetworks",
          "location": "westeurope",
          "properties": {
            "addressSpace": {
              "addressPrefixes": [
                "10.20.0.0/16"
              ]
            },
            "subnets": [
              {
                "name": "app",
                "properties": {
                  "addressPrefix": "10.20.1.0/24",
                  "provisioningState": "Succeeded"
                },
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/app"
              },
              {
                "name": "data",
                "properties": {
                  "addressPrefix": "10.20.2.0/24",
                  "provisioningState": "Succeeded"
                },
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/data"
              }
            ],
            "provisioningState": "Succeeded"
          },
          "apiVersion": "2024-05-01"
        },
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet",
          "name": "pay-vnet",
          "type": "Microsoft.Network/virtualNetworks",
          "location": "westeurope",
          "properties": {
            "addressSpace": {
              "addressPrefixes": [
                "10.20.0.0/16"
              ]
            },
            "subnets": [
              {
                "name": "app",
                "properties": {
                  "addressPrefix": "10.20.1.0/24"
                }
              },
              {
                "name": "data",
                "properties": {
                  "addressPrefix": "10.20.2.0/24"
                }
              }
            ],
            "provisioningState": "Succeeded"
          },
          "apiVersion": "2024-05-01"
        },
        "delta": [
          {
            "path": "properties.subnets",
            "propertyChangeType": "Modify",
            "before": [
              {
                "name": "app",
                "properties": {
                  "addressPrefix": "10.20.1.0/24",
                  "provisioningState": "Succeeded"
                },
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/app"
              },
              {
                "name": "data",
                "properties": {
                  "addressPrefix": "10.20.2.0/24",
                  "provisioningState": "Succeeded"
                },
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/pay-vnet/subnets/data"
              }
            ],
            "after": [
              {
                "name": "app",
                "properties": {
                  "addressPrefix": "10.20.1.0/24"
                }
              },
              {
                "name": "data",
                "properties": {
                  "addressPrefix": "10.20.2.0/24"
                }
              }
            ]
          }
        ]
      },
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
        "changeType": "NoChange",
        "before": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
          "name": "pay-id",
          "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "location": "westeurope",
          "tags": {},
          "properties": {
            "tenantId": "00000000-0000-0000-0000-000000000002",
            "principalId": "cc32486d-a92c-4518-a474-e4b1223fbb67",
            "clientId": "362bd431-c3ba-4bf4-995c-746d4920236a"
          },
          "apiVersion": "2023-01-31"
        },
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.ManagedIdentity/userAssignedIdentities/pay-id",
          "name": "pay-id",
          "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "location": "westeurope",
          "tags": {},
          "properties": {
            "tenantId": "00000000-0000-0000-0000-000000000002",
            "principalId": "cc32486d-a92c-4518-a474-e4b1223fbb67",
            "clientId": "362bd431-c3ba-4bf4-995c-746d4920236a"
          },
          "apiVersion": "2023-01-31"
        },
        "delta": []
      },
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
        "changeType": "NoChange",
        "before": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
          "name": "pay-kv-wq6hmixbuy3ux",
          "type": "Microsoft.KeyVault/vaults",
          "location": "westeurope",
          "properties": {
            "provisioningState": "Succeeded",
            "tenantId": "00000000-0000-0000-0000-000000000002",
            "vaultUri": "https://pay-kv-wq6hmixbuy3ux.vault.azure.net/",
            "enableSoftDelete": false,
            "accessPolicies": [],
            "sku": {
              "family": "A",
              "name": "standard"
            }
          },
          "apiVersion": "2023-07-01"
        },
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.KeyVault/vaults/pay-kv-wq6hmixbuy3ux",
          "name": "pay-kv-wq6hmixbuy3ux",
          "type": "Microsoft.KeyVault/vaults",
          "location": "westeurope",
          "properties": {
            "provisioningState": "Succeeded",
            "tenantId": "00000000-0000-0000-0000-000000000002",
            "vaultUri": "https://pay-kv-wq6hmixbuy3ux.vault.azure.net/",
            "enableSoftDelete": false,
            "accessPolicies": [],
            "sku": {
              "family": "A",
              "name": "standard"
            }
          },
          "apiVersion": "2023-07-01"
        },
        "delta": []
      }
    ]
  }
}
```

</details>

**A template error** fails validation before anything is created (`variables.vnetName` uses
`parameters('nope')`):

<details><summary>Request (100 lines)</summary>

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/bad/validate?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "mode": "Incremental",
    "template": {
      "$schema": "https://schema.management.azure.com/schemas/2019-04-01/deploymentTemplate.json#",
      "contentVersion": "1.0.0.0",
      "parameters": {
        "prefix": {
          "type": "string",
          "defaultValue": "pay"
        },
        "location": {
          "type": "string",
          "defaultValue": "[resourceGroup().location]"
        },
        "subnets": {
          "type": "array",
          "defaultValue": [
            "app",
            "data"
          ]
        }
      },
      "variables": {
        "vnetName": "[concat(parameters('nope'), '-vnet')]",
        "idName": "[concat(parameters('prefix'), '-id')]"
      },
      "resources": [
        {
          "type": "Microsoft.Network/virtualNetworks",
          "apiVersion": "2024-05-01",
          "name": "[variables('vnetName')]",
          "location": "[parameters('location')]",
          "properties": {
            "addressSpace": {
              "addressPrefixes": [
                "10.20.0.0/16"
              ]
            },
            "copy": [
              {
                "name": "subnets",
                "count": "[length(parameters('subnets'))]",
                "input": {
                  "name": "[parameters('subnets')[copyIndex('subnets')]]",
                  "properties": {
                    "addressPrefix": "[concat('10.20.', copyIndex('subnets', 1), '.0/24')]"
                  }
                }
              }
            ]
          }
        },
        {
          "type": "Microsoft.ManagedIdentity/userAssignedIdentities",
          "apiVersion": "2023-01-31",
          "name": "[variables('idName')]",
          "location": "[parameters('location')]"
        },
        {
          "type": "Microsoft.KeyVault/vaults",
          "apiVersion": "2023-07-01",
          "name": "[concat(parameters('prefix'), '-kv-', uniqueString(resourceGroup().id))]",
          "location": "[parameters('location')]",
          "dependsOn": [
            "[resourceId('Microsoft.ManagedIdentity/userAssignedIdentities', variables('idName'))]"
          ],
          "properties": {
            "tenantId": "[subscription().tenantId]",
            "sku": {
              "family": "A",
              "name": "standard"
            }
          }
        }
      ],
      "outputs": {
        "vnetId": {
          "type": "string",
          "value": "[resourceId('Microsoft.Network/virtualNetworks', variables('vnetName'))]"
        },
        "principalId": {
          "type": "string",
          "value": "[reference(resourceId('Microsoft.ManagedIdentity/userAssignedIdentities', variables('idName'))).principalId]"
        },
        "subnetCount": {
          "type": "int",
          "value": "[length(reference(variables('vnetName')).subnets)]"
        }
      }
    },
    "parameters": {}
  }
}
```

</details>

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": {
    "code": "InvalidTemplate",
    "message": "Deployment template validation failed: 'The template parameter 'nope' is not found.'"
  }
}
```

- **`mode: Incremental`** (the default) adds and updates resources and leaves others in the group.
  **`Complete`** also deletes resources in the group that the template doesn't list.
- **Bicep compiles to this JSON** (`az bicep build`), so a Bicep file deploys the same way once built.

---

## 10. Azure RBAC (not available in 0.16.0)

`Microsoft.Authorization` (role definitions and role assignments) isn't in 0.16.0's service list:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "ResourceNotFound",
    "message": "Resource not found: subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions"
  }
}
```

It's in floci-az's nightly builds; [azure-identity-flows.md](azure-identity-flows.md) uses it:

- **Built-in role definitions**, generated from Azure's own list (Owner, Contributor, Reader,
  AcrPull, Key Vault Secrets User, …), looked up with `$filter=roleName eq '<name>'`.
- **Role assignments** at any scope (tenant root, management group, subscription, resource group,
  resource), with Azure's refusals: `409 RoleAssignmentExists` for the same principal, role and
  scope under a second name, and `400 RoleDefinitionDoesNotExist` for an unknown role.
- **"Stored, not enforced":** an assignment grants nothing and its absence denies nothing.

How an assignment looks (Azure's API):

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Authorization/roleAssignments/{new GUID}?api-version=2022-04-01
Content-Type: application/json

{
  "properties": {
    "roleDefinitionId": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/4633458b-17de-408a-b874-0445c86b69e6",
    "principalId": "fbac7462-f638-4afa-98f5-a94cbf7fac65"
  }
}
```

`4633458b-…` is Key Vault Secrets User, and `principalId` is the identity's `principalId` from §5,
not its `clientId`. An assignment is **who** (`principalId`) + **what** (`roleDefinitionId`) +
**where** (the URL's scope). It applies to that scope and everything below it.

Nothing is enforced in 0.16.0 either. An ARM write with **no token at all** succeeded:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/no-token-rg?api-version=2021-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/json

{
  "location": "westeurope"
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/no-token-rg",
  "name": "no-token-rg",
  "type": "Microsoft.Resources/resourceGroups",
  "location": "westeurope",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

`parity: strict` (or `entra.validate-tokens: true`) makes ARM require a valid token, which checks
**who you are**. Roles, which decide **what you may do**, are not checked.

---

## 11. User and application identities

Checks of [azure.md §4, User and application identities](azure.md#user-and-application-identities).

**Token shapes: who is in the token.** These match Azure. An app-only token (client credentials)
names the **service principal**: `oid` is its object id, `idtyp: app`, and there are no user
claims:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=11111111-1111-1111-1111-111111111111
&client_secret=floci-az-dev-secret
&scope=https://graph.microsoft.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiIzMzMzMzMzMy0zMzMzLTMzMzMtMzMzMy0zMzMzMzMzMzMzMzMiLCJhdWQiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20iLCJleHAiOjE3OTYzNjIyOTMsImlhdCI6MTc5NjM1ODY5NCwibmJmIjoxNzk2MzU4Njk0LCJvaWQiOiIzMzMzMzMzMy0zMzMzLTMzMzMtMzMzMy0zMzMzMzMzMzMzMzMiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJpZHR5cCI6ImFwcCIsInV0aSI6ImNvV0hoWHNZT2dmMkdmUmZqbkxORncifQ.Ta_ff7ncJgvbxmhsLb5e7JUKazB4E3SiaFzb6OG5GRztf4XZZcdveP_KyAknvZZzMRTiTA5GVExtHYY7cTvUlRqWBurgFCVb8bJg4XWhoR9A1s9iTYbv938xEqhUz9Vbx6JWbjoP8mglmBSDj4F7lVO61JNfE0UNaVmJoiS6DP8T7ymKrGBRVqMP_gtV-g-pU4fmhqYFL2QkieAZA6nf--mcbIBj76Ti9G5q9co-VSvFUmgJAHMnSoh7c5LfPCWOThYZhrCImFFj_TEvBrl1q89YpLH9zVHgKdq8fLKZzT3L80HXPPNavswU1Njq40Vb6ctVf7Drx_9fWDNylqUEcg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "33333333-3333-3333-3333-333333333333",
  "aud": "https://graph.microsoft.com",
  "exp": 1796362293,
  "iat": 1796358694,
  "nbf": 1796358694,
  "oid": "33333333-3333-3333-3333-333333333333",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "idtyp": "app",
  "uti": "coWHhXsYOgf2GfRfjnLNFw"
}
```

A delegated token (password grant) names the **user** and carries the delegated scope in `scp`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=password
&client_id=11111111-1111-1111-1111-111111111111
&username=dev-user@floci-az.local
&password=anything
&scope=User.Read
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "User.Read",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJleHAiOjE3OTYzNjIyOTMsImlhdCI6MTc5NjM1ODY5NCwibmJmIjoxNzk2MzU4Njk0LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiIxMTExMTExMS0xMTExLTExMTEtMTExMS0xMTExMTExMTExMTEiLCJzY3AiOiJVc2VyLlJlYWQiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJkZXYtdXNlckBmbG9jaS1hei5sb2NhbCIsInV0aSI6InVNcHQtNER6LXBVQnVLTC1rYXF3MEEifQ.fG81VWIg_LJhT_0PQUeq1Eieodmo5hPiDo0RtrPXJdBv94mbtkTfNnqJExsDMGh1luS23abkA-zk2y7CXHFPMGYsvyVF1xw5cbe6Bmy7A3gQW3p2OlStL0vEq3jtFtojlw4f_wwW0NRaHFDFwP8jMEQaF0iltIQXrRidozZVM1vIl54iobL9iv60FasBTUd0Xih7R1rfrA8HAtrs1VrIwFXplgvKnWqEFYUPQc_GTgKazRL2g3q0YGLqd-jQmydHzWKnvz-WLlRKZbnG6tFXDzidDlchS0sBp8GIvX5fb-OIdvVKleh4Y4dr62CCGmgt6By30rBnkiwwgbXXVtETmQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "11111111-1111-1111-1111-111111111111",
  "exp": 1796362293,
  "iat": 1796358694,
  "nbf": 1796358694,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "11111111-1111-1111-1111-111111111111",
  "scp": "User.Read",
  "preferred_username": "dev-user@floci-az.local",
  "uti": "uMpt-4Dz-pUBuKL-kaqw0A"
}
```

**Application permissions.** An app registration can ask for one, and floci-az stores the request.
`df021288-…` is Graph's `User.Read.All`, application type (`"type": "Role"`):

```http
POST /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "displayName": "hr-sync",
  "requiredResourceAccess": [
    {
      "resourceAppId": "00000003-0000-0000-c000-000000000000",
      "resourceAccess": [
        {
          "id": "df021288-bdef-4463-88db-98f22de89214",
          "type": "Role"
        }
      ]
    }
  ]
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "09b54b76-c179-4846-ab86-6746cf1f8ddc",
  "deletedDateTime": null,
  "appId": "a01ec7b6-9299-4008-b9ab-c8ca9ffea105",
  "displayName": "hr-sync",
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
  "requiredResourceAccess": [
    {
      "resourceAppId": "00000003-0000-0000-c000-000000000000",
      "resourceAccess": [
        {
          "id": "df021288-bdef-4463-88db-98f22de89214",
          "type": "Role"
        }
      ]
    }
  ],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": []
}
```

In Azure, admin consent then creates an **app role assignment** on the app's service principal, and
its app-only Graph token gets `"roles": ["User.Read.All"]`. floci-az has neither:

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%27a01ec7b6-9299-4008-b9ab-c8ca9ffea105%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "a01ec7b6-9299-4008-b9ab-c8ca9ffea105",
      "id": "c6faa18a-7f64-36a8-857f-67a484cdefd5"
    }
  ]
}
```

```http
POST /v1.0/servicePrincipals/c6faa18a-7f64-36a8-857f-67a484cdefd5/appRoleAssignments HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "principalId": "c6faa18a-7f64-36a8-857f-67a484cdefd5",
  "resourceId": "00000000-0000-0000-0000-000000000010",
  "appRoleId": "df021288-bdef-4463-88db-98f22de89214"
}
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/servicePrincipals/c6faa18a-7f64-36a8-857f-67a484cdefd5/appRoleAssignments"
  }
}
```

```http
POST /v1.0/applications/09b54b76-c179-4846-ab86-6746cf1f8ddc/addPassword HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "passwordCredential": {
    "displayName": "sync"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "customKeyIdentifier": null,
  "displayName": "sync",
  "endDateTime": "2028-12-03T04:31:34.493488508Z",
  "hint": "HNU",
  "keyId": "2f6057fa-1cdf-4cca-add0-0a54e0e3da06",
  "secretText": "HNUgcsACiF4aTE4VzLA_JdK3jOFS_sUMBz75SSgb",
  "startDateTime": "2026-12-04T04:31:34.493488508Z",
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#microsoft.graph.passwordCredential"
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=a01ec7b6-9299-4008-b9ab-c8ca9ffea105
&client_secret=HNUgcsACiF4aTE4VzLA_JdK3jOFS_sUMBz75SSgb
&scope=https://graph.microsoft.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiJjNmZhYTE4YS03ZjY0LTM2YTgtODU3Zi02N2E0ODRjZGVmZDUiLCJhdWQiOiJodHRwczovL2dyYXBoLm1pY3Jvc29mdC5jb20iLCJleHAiOjE3OTYzNjIyOTQsImlhdCI6MTc5NjM1ODY5NSwibmJmIjoxNzk2MzU4Njk1LCJvaWQiOiJjNmZhYTE4YS03ZjY0LTM2YTgtODU3Zi02N2E0ODRjZGVmZDUiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiJhMDFlYzdiNi05Mjk5LTQwMDgtYjlhYi1jOGNhOWZmZWExMDUiLCJpZHR5cCI6ImFwcCIsInV0aSI6IjNyZnEzRjRRbzJzYkhNZ0l5STZjaHcifQ.UwIydmiwL2fJc2yUbXiPmnEjRWNBPjIRau7DJy-ao9ecGxHTYSzAP416hB2w5p3QSYa02pWLm5bL98fSM732G4Zs4kFCmHKVZ5-c5tI0FYbvsQD2UxOMlXdAvQxJMM9Yf4ItK5AHUWXB6Xsn3cARb7nZm2QdR-l-MbFs3FUBXUJ0RkYarVFcFIydmPjfOQVFFyG9Z2oD7hgDNm_HzFIaLknNhWi2jqEakA-Nwz7MYXCHH1eehXUN891i4lF4WMF4PGfeQzOGTj-DbIYrXYGEE5tsH3tA2w4BkjVK_dFK3-4R6Kso0laIAEHH82o7kCs8sVySPG5bWwPaG7IMaTtutQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "c6faa18a-7f64-36a8-857f-67a484cdefd5",
  "aud": "https://graph.microsoft.com",
  "exp": 1796362294,
  "iat": 1796358695,
  "nbf": 1796358695,
  "oid": "c6faa18a-7f64-36a8-857f-67a484cdefd5",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "a01ec7b6-9299-4008-b9ab-c8ca9ffea105",
  "idtyp": "app",
  "uti": "3rfq3F4Qo2sbHMgIyI6chw"
}
```

No `roles` claim in the token.

**Permissions aren't checked.** A delegated `User.Read` token can list every app registration
(Azure: `403`, it needs `Application.Read.All`):

```http
GET /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $USER_TOKEN
```

<details><summary>Response (157 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications",
  "value": [
    {
      "id": "5fa02364-2b0e-4b39-86b9-1c837bf7cf8f",
      "deletedDateTime": null,
      "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
      "displayName": "orders-api",
      "createdDateTime": "2026-12-04T04:28:55.181400878Z",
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
          "displayName": "ci",
          "endDateTime": "2028-12-03T04:28:55.185939795Z",
          "hint": "DsX",
          "keyId": "4e74159c-5f35-4165-b4d3-544402d7aca8",
          "secretText": null,
          "startDateTime": "2026-12-04T04:28:55.185939795Z"
        }
      ]
    },
    {
      "id": "22222222-2222-2222-2222-222222222222",
      "deletedDateTime": null,
      "appId": "11111111-1111-1111-1111-111111111111",
      "displayName": "floci-az dev app",
      "createdDateTime": "2026-12-04T04:27:55.387411045Z",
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
          "displayName": null,
          "endDateTime": null,
          "hint": "flo",
          "keyId": "dev",
          "secretText": null,
          "startDateTime": null
        }
      ]
    },
    {
      "id": "09b54b76-c179-4846-ab86-6746cf1f8ddc",
      "deletedDateTime": null,
      "appId": "a01ec7b6-9299-4008-b9ab-c8ca9ffea105",
      "displayName": "hr-sync",
      "createdDateTime": "2026-12-04T04:31:34.486313049Z",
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
      "requiredResourceAccess": [
        {
          "resourceAppId": "00000003-0000-0000-c000-000000000000",
          "resourceAccess": [
            {
              "id": "df021288-bdef-4463-88db-98f22de89214",
              "type": "Role"
            }
          ]
        }
      ],
      "keyCredentials": [],
      "tags": [],
      "notes": null,
      "passwordCredentials": [
        {
          "customKeyIdentifier": null,
          "displayName": "sync",
          "endDateTime": "2028-12-03T04:31:34.493488508Z",
          "hint": "HNU",
          "keyId": "2f6057fa-1cdf-4cca-add0-0a54e0e3da06",
          "secretText": null,
          "startDateTime": "2026-12-04T04:31:34.493488508Z"
        }
      ]
    }
  ]
}
```

</details>

…and so can a request with no token at all (Azure: `401`):

```http
GET /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4577
```

<details><summary>Response (157 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications",
  "value": [
    {
      "id": "5fa02364-2b0e-4b39-86b9-1c837bf7cf8f",
      "deletedDateTime": null,
      "appId": "fd31f3e8-6243-45eb-9ce0-7607db35ba61",
      "displayName": "orders-api",
      "createdDateTime": "2026-12-04T04:28:55.181400878Z",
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
          "displayName": "ci",
          "endDateTime": "2028-12-03T04:28:55.185939795Z",
          "hint": "DsX",
          "keyId": "4e74159c-5f35-4165-b4d3-544402d7aca8",
          "secretText": null,
          "startDateTime": "2026-12-04T04:28:55.185939795Z"
        }
      ]
    },
    {
      "id": "22222222-2222-2222-2222-222222222222",
      "deletedDateTime": null,
      "appId": "11111111-1111-1111-1111-111111111111",
      "displayName": "floci-az dev app",
      "createdDateTime": "2026-12-04T04:27:55.387411045Z",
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
          "displayName": null,
          "endDateTime": null,
          "hint": "flo",
          "keyId": "dev",
          "secretText": null,
          "startDateTime": null
        }
      ]
    },
    {
      "id": "09b54b76-c179-4846-ab86-6746cf1f8ddc",
      "deletedDateTime": null,
      "appId": "a01ec7b6-9299-4008-b9ab-c8ca9ffea105",
      "displayName": "hr-sync",
      "createdDateTime": "2026-12-04T04:31:34.486313049Z",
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
      "requiredResourceAccess": [
        {
          "resourceAppId": "00000003-0000-0000-c000-000000000000",
          "resourceAccess": [
            {
              "id": "df021288-bdef-4463-88db-98f22de89214",
              "type": "Role"
            }
          ]
        }
      ],
      "keyCredentials": [],
      "tags": [],
      "notes": null,
      "passwordCredentials": [
        {
          "customKeyIdentifier": null,
          "displayName": "sync",
          "endDateTime": "2028-12-03T04:31:34.493488508Z",
          "hint": "HNU",
          "keyId": "2f6057fa-1cdf-4cca-add0-0a54e0e3da06",
          "secretText": null,
          "startDateTime": "2026-12-04T04:31:34.493488508Z"
        }
      ]
    }
  ]
}
```

</details>

**Not available in 0.16.0:** Entra directory roles, role definitions, Azure RBAC (§10), and reading
a user by UPN:

```http
GET /v1.0/directoryRoles HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/directoryRoles"
  }
}
```

```http
GET /v1.0/roleManagement/directory/roleDefinitions HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/roleManagement/directory/roleDefinitions"
  }
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleAssignments?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "ResourceNotFound",
    "message": "Resource not found: subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleAssignments"
  }
}
```

```http
GET /v1.0/users/dev-user@floci-az.local HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/users/dev-user@floci-az.local"
  }
}
```

So floci-az shows **who** a token is for, correctly for both kinds of identity. It can't show
**what** either may do: none of the three permission systems (Azure RBAC, Entra API permissions,
directory roles) is modelled.

## 12. Signing in as a user or as an app

Checks of [azure.md §4, Users and apps both authenticate](azure.md#users-and-apps-both-authenticate).

**The credential is on the application object; the identity is the service principal.** An app
with a web redirect URI and a public-client redirect URI, then a secret:

```http
POST /v1.0/applications HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "displayName": "billing-worker",
  "web": {
    "redirectUris": [
      "https://billing.local/callback"
    ]
  },
  "publicClient": {
    "redirectUris": [
      "http://localhost:8400"
    ]
  }
}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "08f36e81-f66e-4826-a0fa-1164d2760780",
  "deletedDateTime": null,
  "appId": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "displayName": "billing-worker",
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
    "redirectUris": [
      "https://billing.local/callback"
    ]
  },
  "spa": {
    "redirectUris": []
  },
  "publicClient": {
    "redirectUris": [
      "http://localhost:8400"
    ]
  },
  "requiredResourceAccess": [],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": []
}
```

```http
POST /v1.0/applications/08f36e81-f66e-4826-a0fa-1164d2760780/addPassword HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
Content-Type: application/json

{
  "passwordCredential": {
    "displayName": "ci"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "customKeyIdentifier": null,
  "displayName": "ci",
  "endDateTime": "2028-12-03T04:31:35.575249133Z",
  "hint": "JD~",
  "keyId": "d047c2f3-ab9b-46fe-9b5b-45f5e21427ed",
  "secretText": "JD~1HA50XzSGWZvQG-nJ.YY~RWTRO5JXcWwfGO9.",
  "startDateTime": "2026-12-04T04:31:35.575249133Z",
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#microsoft.graph.passwordCredential"
}
```

The secret is on the application object (`passwordCredentials`):

```http
GET /v1.0/applications/08f36e81-f66e-4826-a0fa-1164d2760780 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications/$entity",
  "id": "08f36e81-f66e-4826-a0fa-1164d2760780",
  "deletedDateTime": null,
  "appId": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "displayName": "billing-worker",
  "createdDateTime": "2026-12-04T04:31:35.573857591Z",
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
    "redirectUris": [
      "https://billing.local/callback"
    ]
  },
  "spa": {
    "redirectUris": []
  },
  "publicClient": {
    "redirectUris": [
      "http://localhost:8400"
    ]
  },
  "requiredResourceAccess": [],
  "keyCredentials": [],
  "tags": [],
  "notes": null,
  "passwordCredentials": [
    {
      "customKeyIdentifier": null,
      "displayName": "ci",
      "endDateTime": "2028-12-03T04:31:35.575249133Z",
      "hint": "JD~",
      "keyId": "d047c2f3-ab9b-46fe-9b5b-45f5e21427ed",
      "secretText": null,
      "startDateTime": "2026-12-04T04:31:35.575249133Z"
    }
  ]
}
```

The service principal (`2f49ee8c-…`), found by `appId`. floci-az doesn't serve it by id, so its
credentials can't be read here; in Azure, a service principal created from an app registration
has none of its own:

```http
GET /v1.0/servicePrincipals?$filter=appId%20eq%20%278f0f61c5-0c40-4f1e-9f27-c8cbe55a8896%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "appId": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
      "id": "2f49ee8c-807b-327f-b41f-8159f86c5d42"
    }
  ]
}
```

```http
GET /v1.0/servicePrincipals/2f49ee8c-807b-327f-b41f-8159f86c5d42 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/json

{
  "error": {
    "code": "BadRequest",
    "message": "Unsupported Graph endpoint: v1.0/servicePrincipals/2f49ee8c-807b-327f-b41f-8159f86c5d42"
  }
}
```

**Client credentials** with that `client_id` and secret: `oid` is the service principal's id, `azp`
the app's `client_id`:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896
&client_secret=JD~1HA50XzSGWZvQG-nJ.YY~RWTRO5JXcWwfGO9.
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiIyZjQ5ZWU4Yy04MDdiLTMyN2YtYjQxZi04MTU5Zjg2YzVkNDIiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tIiwiZXhwIjoxNzk2MzYyMjk1LCJpYXQiOjE3OTYzNTg2OTYsIm5iZiI6MTc5NjM1ODY5Niwib2lkIjoiMmY0OWVlOGMtODA3Yi0zMjdmLWI0MWYtODE1OWY4NmM1ZDQyIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiOGYwZjYxYzUtMGM0MC00ZjFlLTlmMjctYzhjYmU1NWE4ODk2IiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiJxdWZaSDRDd2RRMWJOdXJFcXgtN3dRIn0.EII3YO0RqWnBce-y7iMTl9x9pFVwS5hEaKe9Aewbg86BhDxpgi63yfl6TjH1sZiQr_yYYqIGyDhnUbUZiUU14Q1DfnFUTrrqgqN7cEN4obJlI00surrO-jotELlHXVnvjJOAz8xk-bWK1JVVGnALtzo1bSGzRAT_wjuTxxGFT_SUlmfMrGXRB9Ak8CGPvDExU4dFJtBdzJQ47oGoyeZXqH83VsloIrLd4--CqEtdmua6Ujw1mXvfIv5zu1A-FtYmlqB1oPD97K0m41NKqDMhwSLggP1bmpjgcYQ1bniPz3gSv2CbOEXv21HQWwG69NZ1ZBM698MlnFA9kAUeOWQ7aQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "2f49ee8c-807b-327f-b41f-8159f86c5d42",
  "aud": "https://management.azure.com",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "2f49ee8c-807b-327f-b41f-8159f86c5d42",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "idtyp": "app",
  "uti": "qufZH4CwdQ1bNurEqx-7wQ"
}
```

`azp` (the `client_id`) says which app definition was used; `oid` says which identity signed in.

**A user signing in through the app.** As a public client (PKCE, no secret, the
`http://localhost:8400` redirect):

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896&redirect_uri=http%3A%2F%2Flocalhost%3A8400&response_type=code&scope=openid+User.Read&state=s1&code_challenge=_FmG_wKBG8jEfaW3ZnQp0NsP-KOlCOZ9MPsDhuMjCS8&code_challenge_method=S256 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 302 Found
Location: http://localhost:8400?code=5e947084-c276-49fb-8035-28e55826995f&state=s1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896
&code=5e947084-c276-49fb-8035-28e55826995f
&redirect_uri=http://localhost:8400
&code_verifier=Gr856EXBf_aTlV9L7dByvVIW52pO4_yyOHrOxWVKuOM
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "User.Read",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJleHAiOjE3OTYzNjIyOTUsImlhdCI6MTc5NjM1ODY5NiwibmJmIjoxNzk2MzU4Njk2LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJzY3AiOiJvcGVuaWQgVXNlci5SZWFkIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJxenMxR0ZBSWtqdEpQNXRqQ2dKOGlRIn0.P_IkIzmqma45ArSlBdAo3oLaJeVFMYWCGY9fdjroIYuKZk4FERlFUf24YxJvnPGWhxFxh7mlQkCo_EszewpC5rmTGjD7qKs-x_0PhofnrQiooKr5gfE6Tfw7WsW-HLAzUOmeZvOjYeptfVLW3tzfjnt7UR6e7QKlqWgXNM9uIMu6wgjHDvNrQ_j-w3gxeDKS-x57vQuVTw40p5HjCKWIYyKmowCosWkQg9V6KBJTwmCE30zLw-lR2YJdGRCyUg5AI0RnEAcUQr9M0TyxIfBHU4N0w8I2ezZ-r2MTxkjgFK22TukGhvp6rG-46VSY-REMzoho94z9nitfPfi_ADTMhg",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJleHAiOjE3OTYzNjIyOTUsImlhdCI6MTc5NjM1ODY5NiwibmJmIjoxNzk2MzU4Njk2LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJzY3AiOiJVc2VyLlJlYWQiLCJuYW1lIjoiZmxvY2ktYXogZGV2IHVzZXIiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJkZXYtdXNlckBmbG9jaS1hei5sb2NhbCIsImVtYWlsIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJQQ2tDYnJBakpYa2hPTGE0c01KM3Z3In0.fG4qJcNMO3hShdZe2AY1-nzrbQDN1Rumtcx8-VEIcPZBXU_L77rS_Et80yLxGglcQVrjIJh4dv6h0nv33QerozFlmSB-grOZaLAnQ3NaF3kqB7h9jDrClCXcjBD5M-Z3VlS6vD4ov66EfdWYnkFqa7vM7_AROf5Scp3x-tVlcwXzv4b5Lc3bX4qzCdEigN05KGqjnPg6R7knKncWr2xL345jg0LQXfkXn9Olmtkl85LOJLnbBD1Gv_xfwkgCKrZs-j85UvMb1HPbo4hq2bBExkqYMCAdecX9XQs0m9oY_1QXd114p_K1jNNNNrpvDp11NoOEsBIQGpJPDgl2BQ6CAQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "scp": "openid User.Read",
  "preferred_username": "dev-user@floci-az.local",
  "uti": "qzs1GFAIkjtJP5tjCgJ8iQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "scp": "User.Read",
  "name": "floci-az dev user",
  "preferred_username": "dev-user@floci-az.local",
  "email": "dev-user@floci-az.local",
  "uti": "PCkCbrAjJXkhOLa4sMJ3vw"
}
```

As a confidential client (PKCE and the secret, the `https://billing.local/callback` redirect):

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896&redirect_uri=https%3A%2F%2Fbilling.local%2Fcallback&response_type=code&scope=openid+User.Read&state=s1&code_challenge=7XpRa8wh-Ch_6G07eS7gV1__6j21Yz0iVpboyPHxLaU&code_challenge_method=S256 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 302 Found
Location: https://billing.local/callback?code=08df3d1b-3e68-4b1a-b46c-646ee3defedb&state=s1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896
&code=08df3d1b-3e68-4b1a-b46c-646ee3defedb
&redirect_uri=https://billing.local/callback
&code_verifier=QYrB-jzkbXGRBmZV8Xqgi06b1B2ALnC3gEFCnyKP7og
&client_secret=JD~1HA50XzSGWZvQG-nJ.YY~RWTRO5JXcWwfGO9.
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "scope": "User.Read",
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJleHAiOjE3OTYzNjIyOTUsImlhdCI6MTc5NjM1ODY5NiwibmJmIjoxNzk2MzU4Njk2LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJzY3AiOiJvcGVuaWQgVXNlci5SZWFkIiwicHJlZmVycmVkX3VzZXJuYW1lIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJVbmZkX0dqdEZQTjc4ZUw0S2RxOUR3In0.AcQn1XE0Sznw1GtB83a6d5kbrPRT6ZKHixXnRe52i5DpX0mglgpvz7x_7AUcB_yrDSjP-bZYVeItb21d8dSbjtbeCIOVigO28r4USWuCRLtfOo3Wx7jdsF96hv0JwyDT33iYzghU6pD7YV0ulJkY9HtLxOBxSBfh5GhM_61P5ECNEXhtM0lZ-aDlcfJuiANRgM2yrMX2QQJSmq0G0qCQXqMd-LkdH4k_r-vdaaO5OLq8RNDuJ_zfXMRtOuksHcU2FlmPTFhAqC9EcX7_Doh3BezupMkH5gEUPCFSr6RqHEa4MTfNoszFeNErcgPMa6CCcCwJOX62YPKPdlCVgm-nMg",
  "id_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJhdWQiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJleHAiOjE3OTYzNjIyOTUsImlhdCI6MTc5NjM1ODY5NiwibmJmIjoxNzk2MzU4Njk2LCJvaWQiOiI5Y2VjNWNmNS1lMTM0LTMxM2QtYjcxZS1iNTFiMWNjZTYyZTIiLCJ0aWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDIiLCJ2ZXIiOiIyLjAiLCJhenAiOiI4ZjBmNjFjNS0wYzQwLTRmMWUtOWYyNy1jOGNiZTU1YTg4OTYiLCJzY3AiOiJVc2VyLlJlYWQiLCJuYW1lIjoiZmxvY2ktYXogZGV2IHVzZXIiLCJwcmVmZXJyZWRfdXNlcm5hbWUiOiJkZXYtdXNlckBmbG9jaS1hei5sb2NhbCIsImVtYWlsIjoiZGV2LXVzZXJAZmxvY2ktYXoubG9jYWwiLCJ1dGkiOiJ6emN6cnRUOV9Jc1didWpYNnJ0WjR3In0.QCfIL7HacZomqJYxnvtyQkyKk3tGx2YdlfNpDgCpbds2cDI6wGWY47VK0iTF_ziJNnl1F8OfVRQihk--iC8pp_E_t3XCczipdSOXc6faoHFsCT3ND4j3U_7-l1nZ74up2FaUKZWuZCHsWtyb-hQrl9Jja0DblyE6_WKPgL9x4oIAAZiw8Fshc4R9eFVd6XdqNeiU8uFJP3ZpONLr8kK8_cSK0LRyEx6L-QEQdI7UoP8DRyd6Z5p1vz9xPcY9mK8KFNUxjgr8urW910sFHzSP76VntUc7K26WTAAXhB6ZvdxmsLkXkBnD0Acmth4uMoVEYixYKcrSmgfSGU89EpguYQ"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "scp": "openid User.Read",
  "preferred_username": "dev-user@floci-az.local",
  "uti": "Unfd_GjtFPN78eL4Kdq9Dw"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "aud": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "9cec5cf5-e134-313d-b71e-b51b1cce62e2",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "scp": "User.Read",
  "name": "floci-az dev user",
  "preferred_username": "dev-user@floci-az.local",
  "email": "dev-user@floci-az.local",
  "uti": "zzczrtT9_IsWbujX6rtZ4w"
}
```

Both get the **user's** token (`oid` `9cec5cf5-…`), and `azp` records the app.

**A code is bound to its `redirect_uri`.** A code issued for `http://localhost:8400`, redeemed with
another redirect URI:

```http
GET /00000000-0000-0000-0000-000000000002/oauth2/v2.0/authorize?client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896&redirect_uri=http%3A%2F%2Flocalhost%3A8400&response_type=code&scope=openid+User.Read&state=s1&code_challenge=U41-23rZ2VYKO_4OXx4-htixXKb6CBqDb-VDzn0a02w&code_challenge_method=S256 HTTP/1.1
Host: 127.0.0.1:4577
```

```http
HTTP/1.1 302 Found
Location: http://localhost:8400?code=20d04892-0f24-41c5-8286-2a4b2a12ed9c&state=s1
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896
&code=20d04892-0f24-41c5-8286-2a4b2a12ed9c
&redirect_uri=https://evil.example/cb
&code_verifier=_Lvj0WKveDbfYRD49ecjZ7ydvsM-dXA43hXr8n_r6Yw
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json

{
  "error": "invalid_grant",
  "error_description": "AADSTS70000: redirect_uri does not match the authorization request\r\nTrace ID: cf9a0d81-7f97-46e6-8e15-7888a97bc635\r\nCorrelation ID: 4c0f790e-bbbf-4b85-9ec9-af319439c7a3\r\nTimestamp: 2026-12-04 04:31:36Z",
  "error_codes": [
    70000
  ],
  "timestamp": "2026-12-04 04:31:36Z",
  "trace_id": "cf9a0d81-7f97-46e6-8e15-7888a97bc635",
  "correlation_id": "4c0f790e-bbbf-4b85-9ec9-af319439c7a3",
  "error_uri": "https://login.microsoftonline.com/error?code=70000"
}
```

So a code stolen in transit can't be redeemed by a different redirect URI. PKCE adds the same
protection for public clients: without the verifier, the code is useless.

**A managed identity has no application object**, so there's nowhere to put a secret (§5's
identity's `clientId`):

```http
GET /v1.0/applications?$filter=appId%20eq%20%278544efa1-f751-4390-9225-4e42de384f8a%27 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $GRAPH_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#applications",
  "value": []
}
```

**Not enforced by floci-az.** A `client_id` with no app registration and no service principal, and
any secret, gets a token (Azure: `AADSTS7000229`, missing service principal; with
`validate-client-credentials`: `AADSTS700016`):

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=12345678-0000-0000-0000-00000000abcd
&client_secret=whatever
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyL3YyLjAiLCJzdWIiOiI1NjA4Mzg5Yi1kN2E3LTMwY2ItYjc2MS1jN2Q5NjI3YTg5ZmIiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tIiwiZXhwIjoxNzk2MzYyMjk1LCJpYXQiOjE3OTYzNTg2OTYsIm5iZiI6MTc5NjM1ODY5Niwib2lkIjoiNTYwODM4OWItZDdhNy0zMGNiLWI3NjEtYzdkOTYyN2E4OWZiIiwidGlkIjoiMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAyIiwidmVyIjoiMi4wIiwiYXpwIjoiMTIzNDU2NzgtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDBhYmNkIiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiJLaXV5Q0JyTTJSSm1MVkEySlE5ejFnIn0.mrBnGX2C2L-ZFyXnmxky8iV_KR7PXSnFHkIVSCuaTPlpm56yWtDaX0XVQaGG_HNW5uilm2S8R91Y7o67f90mkjA7CeK1_ZYdhEWtEUxm-A_dEI19Bt7U5WyN6OrmTdFG-yyk7odsd7Ybaa4dMAmAJ5un9loDRNA_n8DzVXXandmO4tgCGMM65Nd3Hk--IS4-72V4Vd2xTi_5GKn7gHLMMkYrcBCETK8JCfLBcdrMRobLgLXuT-ABOy_GMXL6SaBzW8CiOPbR5mj2j8o2fuHFcFl1V7BeE0U_Z7b4j0Pz_ATE4ljXg5PzK8xQLbV1yV9I1XcoW7VI40g0FFbm27EeWw"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/00000000-0000-0000-0000-000000000002/v2.0",
  "sub": "5608389b-d7a7-30cb-b761-c7d9627a89fb",
  "aud": "https://management.azure.com",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "5608389b-d7a7-30cb-b761-c7d9627a89fb",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "2.0",
  "azp": "12345678-0000-0000-0000-00000000abcd",
  "idtyp": "app",
  "uti": "KiuyCBrM2RJmLVA2JQ9z1g"
}
```

The same app's token from another tenant has the same `oid` (`2f49ee8c-…`). In Azure each tenant
has its own service principal, so the `oid` would differ (or `AADSTS7000229` if there's none):

```http
POST /aaaaaaaa-0000-0000-0000-000000000001/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4577
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
&client_id=8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896
&client_secret=JD~1HA50XzSGWZvQG-nJ.YY~RWTRO5JXcWwfGO9.
&scope=https://management.azure.com/.default
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "token_type": "Bearer",
  "expires_in": 3599,
  "ext_expires_in": 3599,
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6Im5yWGJtSmdsSFROODhTWmo0YzlOQS13ayJ9.eyJpc3MiOiJodHRwOi8vMTI3LjAuMC4xOjQ1NzcvYWFhYWFhYWEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxL3YyLjAiLCJzdWIiOiIyZjQ5ZWU4Yy04MDdiLTMyN2YtYjQxZi04MTU5Zjg2YzVkNDIiLCJhdWQiOiJodHRwczovL21hbmFnZW1lbnQuYXp1cmUuY29tIiwiZXhwIjoxNzk2MzYyMjk1LCJpYXQiOjE3OTYzNTg2OTYsIm5iZiI6MTc5NjM1ODY5Niwib2lkIjoiMmY0OWVlOGMtODA3Yi0zMjdmLWI0MWYtODE1OWY4NmM1ZDQyIiwidGlkIjoiYWFhYWFhYWEtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxIiwidmVyIjoiMi4wIiwiYXpwIjoiOGYwZjYxYzUtMGM0MC00ZjFlLTlmMjctYzhjYmU1NWE4ODk2IiwiaWR0eXAiOiJhcHAiLCJ1dGkiOiItU1BBMERDZmxBTTdCX1doVGJuMFhBIn0.d4jQipBlYciw8pwpF6Q6kdG3_3Qd93IoGUuaao7z0xvWGgDPp8DtFJJjiBDB-9lEalV8I4SxEo5MNRtiXGuGgQ59hKEZXEm6uqilQMho3OP3TuXmsD9CneP1lDr_rxx5Dy5FJvqzLx4CAvkY8ZzImqgmMMsuyHaXmBLk4j6a3Gqdzc7Ue2jlgd8Z3XueVNyqfB6-yIw8fvtbNBK-z-QTRdRq0OA2-YyHfvvAQ87_dlol7Srni5-XW6yODxgu1dmMPJx0Oeikn-CjbfTV-jUFd_Wd0AuNHErKh7yYG0q1TFYn-nYwKAQQ2bcy_goSvA7sMXbzLTOEP7_4Bqhj9ejpbg"
}
```

Decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "nrXbmJglHTN88SZj4c9NA-wk"}
{
  "iss": "http://127.0.0.1:4577/aaaaaaaa-0000-0000-0000-000000000001/v2.0",
  "sub": "2f49ee8c-807b-327f-b41f-8159f86c5d42",
  "aud": "https://management.azure.com",
  "exp": 1796362295,
  "iat": 1796358696,
  "nbf": 1796358696,
  "oid": "2f49ee8c-807b-327f-b41f-8159f86c5d42",
  "tid": "aaaaaaaa-0000-0000-0000-000000000001",
  "ver": "2.0",
  "azp": "8f0f61c5-0c40-4f1e-9f27-c8cbe55a8896",
  "idtyp": "app",
  "uti": "-SPA0DCflAM7B_WhTbn0XA"
}
```

Any tenant id is served from the default directory, so a multi-tenant app looks single-tenant here.

## 13. Load balancer

An Azure Load Balancer (`Microsoft.Network/loadBalancers`) is an L4 (TCP/UDP) load balancer. It's
one resource with several kinds of child objects, which refer to each other by resource id:

```text
load balancer (sku Standard)
├── frontendIPConfigurations   the address clients connect to: a public IP, or a subnet's private IP
├── backendAddressPools        where traffic goes: NIC ipConfigurations (or IPs) join a pool
├── probes                     health checks on each backend (TCP, HTTP, HTTPS)
├── loadBalancingRules         frontend:port → pool:port, only to backends the probe marks healthy
├── inboundNatRules            frontend:port → ONE backend:port (e.g. SSH to a single VM)
└── outboundRules              SNAT for the pool's outbound traffic through the frontend's IP
```

In floci-az all of these are **ARM state only**: they're created, stored and read back, but
nothing listens on the frontend and no traffic is balanced.

**1. A public Standard load balancer**, with a public IP frontend, a backend pool, an HTTP health
probe, a load-balancing rule (80 → 8080) and an inbound NAT rule (50001 → 22). First the public IP,
then the load balancer:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "publicIPAllocationMethod": "Static"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip",
  "name": "web-lb-pip",
  "type": "Microsoft.Network/publicIPAddresses",
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "publicIPAllocationMethod": "Static",
    "ipAddress": "20.0.0.4",
    "provisioningState": "Succeeded"
  }
}
```

<details><summary>Request (78 lines)</summary>

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          }
        }
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool"
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2
        }
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true
        }
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22
        }
      }
    ]
  }
}
```

</details>

<details><summary>Response (96 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb",
  "name": "web-lb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          },
          "privateIPAllocationMethod": "Dynamic",
          "privateIPAddress": "10.0.0.6",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/loadBalancingRules/http"
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/inboundNatRules/ssh-vm1"
      }
    ],
    "inboundNatPools": [],
    "outboundRules": [],
    "provisioningState": "Succeeded"
  }
}
```

</details>

The child objects reference each other **inside the same request**, by the ids they will have
(`…/loadBalancers/web-lb/probes/http-probe`). That's why ARM templates build those ids with
`resourceId()` or `concat(lbId, '/probes/…')`. Every child gets an `id` and its own
`provisioningState`, and the empty collections are returned as `[]`:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (96 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb",
  "name": "web-lb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          },
          "privateIPAllocationMethod": "Dynamic",
          "privateIPAddress": "10.0.0.6",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/loadBalancingRules/http"
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/inboundNatRules/ssh-vm1"
      }
    ],
    "inboundNatPools": [],
    "outboundRules": [],
    "provisioningState": "Succeeded"
  }
}
```

</details>

The rule's settings, as Azure defines them:

| Setting | Meaning |
|---|---|
| `frontendPort` → `backendPort` | the port clients use, and the port on the backends (80 → 8080 here) |
| `probe` | only backends that pass this probe receive traffic |
| `loadDistribution: Default` | spread by a 5-tuple hash (src IP, src port, dst IP, dst port, protocol); `SourceIP` or `SourceIPProtocol` keeps a client on one backend |
| `enableFloatingIP` | `false`: the backend sees its own IP as destination. `true` (Direct Server Return): it sees the frontend IP; used by SQL Always On and some NVAs |
| `idleTimeoutInMinutes` | how long an idle TCP flow is kept |
| `disableOutboundSnat: true` | don't use this rule's frontend for the backends' outbound traffic; recommended when an outbound rule or NAT gateway handles egress |

**2. A backend pool created separately**, through its child endpoint, the way Terraform's
`azurerm_lb_backend_address_pool` does it (it manages the pool as its own resource, not inside the
load balancer's body):

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {}
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "name": "api-pool",
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": [
    {
      "name": "web-pool",
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
      "properties": {
        "provisioningState": "Succeeded"
      }
    },
    {
      "name": "api-pool",
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool",
      "properties": {
        "provisioningState": "Succeeded"
      }
    }
  ]
}
```

**Putting a VM in a pool is done on the NIC**, not on the load balancer: the NIC's ipConfiguration
lists the pools it belongs to (`azurerm_network_interface_backend_address_pool_association` in
Terraform):

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "properties": {
    "ipConfigurations": [
      {
        "name": "ipconfig1",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
          },
          "privateIPAllocationMethod": "Dynamic",
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip"
          },
          "privateIPAddress": "10.0.0.4",
          "primary": true,
          "provisioningState": "Succeeded",
          "loadBalancerBackendAddressPools": [
            {
              "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
            }
          ]
        }
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/networkInterfaces/vm1-nic",
  "name": "vm1-nic",
  "type": "Microsoft.Network/networkInterfaces",
  "location": "westeurope",
  "properties": {
    "ipConfigurations": [
      {
        "name": "ipconfig1",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/web"
          },
          "privateIPAllocationMethod": "Dynamic",
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/vm1-pip"
          },
          "privateIPAddress": "10.0.0.4",
          "primary": true,
          "provisioningState": "Succeeded",
          "loadBalancerBackendAddressPools": [
            {
              "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
            }
          ]
        }
      }
    ],
    "provisioningState": "Succeeded"
  }
}
```

In Azure the pool then lists that NIC back in `backendIPConfigurations`. floci-az doesn't fill that
in:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "name": "web-pool",
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
  "properties": {
    "provisioningState": "Succeeded"
  }
}
```

**3. An internal load balancer** with a static private frontend in the `data` subnet. An internal
frontend has a `subnet` instead of a `publicIPAddress`:

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-private",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/data"
          },
          "privateIPAllocationMethod": "Static",
          "privateIPAddress": "10.10.2.10"
        }
      }
    ],
    "backendAddressPools": [
      {
        "name": "db-pool"
      }
    ]
  }
}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb",
  "name": "db-ilb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-private",
        "properties": {
          "subnet": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/data"
          },
          "privateIPAllocationMethod": "Static",
          "privateIPAddress": "10.10.2.10",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb/frontendIPConfigurations/fe-private"
      }
    ],
    "backendAddressPools": [
      {
        "name": "db-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb/backendAddressPools/db-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "loadBalancingRules": [],
    "probes": [],
    "inboundNatRules": [],
    "inboundNatPools": [],
    "outboundRules": [],
    "provisioningState": "Succeeded"
  }
}
```

This is the shape of the
[AKS egress example in azure.md](azure.md#example-aks-egress-through-palo-alto-firewalls-behind-an-internal-load-balancer):
a Standard internal load balancer in front of firewalls.

**4. An outbound rule.** Outbound traffic from the pool leaves through the frontend's public IP,
with a fixed number of SNAT ports per backend instance. Added by re-PUTting the load balancer with
`outboundRules` (and both pools, so `api-pool` isn't dropped):

<details><summary>Request (99 lines)</summary>

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          }
        }
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool"
      },
      {
        "name": "api-pool"
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2
        }
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true
        }
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22
        }
      }
    ],
    "outboundRules": [
      {
        "name": "egress",
        "properties": {
          "frontendIPConfigurations": [
            {
              "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
            }
          ],
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "protocol": "All",
          "allocatedOutboundPorts": 1024,
          "idleTimeoutInMinutes": 4
        }
      }
    ]
  }
}
```

</details>

<details><summary>Response (122 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb",
  "name": "web-lb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          },
          "privateIPAllocationMethod": "Dynamic",
          "privateIPAddress": "10.0.0.6",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      },
      {
        "name": "api-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/loadBalancingRules/http"
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/inboundNatRules/ssh-vm1"
      }
    ],
    "outboundRules": [
      {
        "name": "egress",
        "properties": {
          "frontendIPConfigurations": [
            {
              "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
            }
          ],
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "protocol": "All",
          "allocatedOutboundPorts": 1024,
          "idleTimeoutInMinutes": 4,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/outboundRules/egress"
      }
    ],
    "inboundNatPools": [],
    "provisioningState": "Succeeded"
  }
}
```

</details>

That's why the `http` rule has `disableOutboundSnat: true`: outbound SNAT is the outbound rule's
job, not the load-balancing rule's.

**5. From an ARM template.** A public IP and a load balancer with a TCP probe and an HTTPS rule; the
load balancer `dependsOn` the public IP, and its children refer to each other through a `lbId`
variable:

<details><summary>Request (113 lines)</summary>

```http
POST /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/lb-1/whatIf?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "properties": {
    "mode": "Incremental",
    "template": {
      "$schema": "https://schema.management.azure.com/schemas/2019-04-01/deploymentTemplate.json#",
      "contentVersion": "1.0.0.0",
      "parameters": {
        "name": {
          "type": "string",
          "defaultValue": "api-lb"
        },
        "location": {
          "type": "string",
          "defaultValue": "[resourceGroup().location]"
        }
      },
      "variables": {
        "pipName": "[concat(parameters('name'), '-pip')]",
        "lbId": "[resourceId('Microsoft.Network/loadBalancers', parameters('name'))]"
      },
      "resources": [
        {
          "type": "Microsoft.Network/publicIPAddresses",
          "apiVersion": "2024-05-01",
          "name": "[variables('pipName')]",
          "location": "[parameters('location')]",
          "sku": {
            "name": "Standard"
          },
          "properties": {
            "publicIPAllocationMethod": "Static"
          }
        },
        {
          "type": "Microsoft.Network/loadBalancers",
          "apiVersion": "2024-05-01",
          "name": "[parameters('name')]",
          "location": "[parameters('location')]",
          "sku": {
            "name": "Standard"
          },
          "dependsOn": [
            "[resourceId('Microsoft.Network/publicIPAddresses', variables('pipName'))]"
          ],
          "properties": {
            "frontendIPConfigurations": [
              {
                "name": "fe",
                "properties": {
                  "publicIPAddress": {
                    "id": "[resourceId('Microsoft.Network/publicIPAddresses', variables('pipName'))]"
                  }
                }
              }
            ],
            "backendAddressPools": [
              {
                "name": "pool"
              }
            ],
            "probes": [
              {
                "name": "tcp443",
                "properties": {
                  "protocol": "Tcp",
                  "port": 443,
                  "intervalInSeconds": 5,
                  "numberOfProbes": 2
                }
              }
            ],
            "loadBalancingRules": [
              {
                "name": "https",
                "properties": {
                  "frontendIPConfiguration": {
                    "id": "[concat(variables('lbId'), '/frontendIPConfigurations/fe')]"
                  },
                  "backendAddressPool": {
                    "id": "[concat(variables('lbId'), '/backendAddressPools/pool')]"
                  },
                  "probe": {
                    "id": "[concat(variables('lbId'), '/probes/tcp443')]"
                  },
                  "protocol": "Tcp",
                  "frontendPort": 443,
                  "backendPort": 443,
                  "disableOutboundSnat": true
                }
              }
            ]
          }
        }
      ],
      "outputs": {
        "publicIp": {
          "type": "string",
          "value": "[reference(variables('pipName')).ipAddress]"
        },
        "ruleCount": {
          "type": "int",
          "value": "[length(reference(parameters('name')).loadBalancingRules)]"
        }
      }
    }
  }
}
```

</details>

<details><summary>Response (91 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "Succeeded",
  "properties": {
    "correlationId": "1c11a568-df2f-4080-88ec-b5048d36606e",
    "changes": [
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip",
        "changeType": "Create",
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip",
          "name": "api-lb-pip",
          "type": "Microsoft.Network/publicIPAddresses",
          "apiVersion": "2024-05-01",
          "location": "westeurope",
          "sku": {
            "name": "Standard"
          },
          "properties": {
            "publicIPAllocationMethod": "Static"
          }
        }
      },
      {
        "resourceId": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb",
        "changeType": "Create",
        "after": {
          "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb",
          "name": "api-lb",
          "type": "Microsoft.Network/loadBalancers",
          "apiVersion": "2024-05-01",
          "location": "westeurope",
          "sku": {
            "name": "Standard"
          },
          "properties": {
            "frontendIPConfigurations": [
              {
                "name": "fe",
                "properties": {
                  "publicIPAddress": {
                    "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip"
                  }
                }
              }
            ],
            "backendAddressPools": [
              {
                "name": "pool"
              }
            ],
            "probes": [
              {
                "name": "tcp443",
                "properties": {
                  "protocol": "Tcp",
                  "port": 443,
                  "intervalInSeconds": 5,
                  "numberOfProbes": 2
                }
              }
            ],
            "loadBalancingRules": [
              {
                "name": "https",
                "properties": {
                  "frontendIPConfiguration": {
                    "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/frontendIPConfigurations/fe"
                  },
                  "backendAddressPool": {
                    "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/backendAddressPools/pool"
                  },
                  "probe": {
                    "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/probes/tcp443"
                  },
                  "protocol": "Tcp",
                  "frontendPort": 443,
                  "backendPort": 443,
                  "disableOutboundSnat": true
                }
              }
            ]
          }
        }
      }
    ]
  }
}
```

</details>

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/lb-1?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

<the same JSON body as the `POST …/lb-1/whatIf` request above>
```

```http
HTTP/1.1 201 Created
Azure-AsyncOperation: http://127.0.0.1:4577/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/lb-1/operationStatuses/20121044554935521872?api-version=2024-03-01
Content-Type: application/json
Retry-After: 1

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/lb-1",
  "name": "lb-1",
  "type": "Microsoft.Resources/deployments",
  "properties": {
    "templateHash": "8065488203815070328",
    "mode": "Incremental",
    "provisioningState": "Accepted",
    "timestamp": "2026-12-04T04:32:01.002275964Z",
    "duration": "PT0S",
    "correlationId": "18e182dd-0eca-4735-abb2-9335c2f48c96",
    "providers": [],
    "dependencies": []
  }
}
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourcegroups/lab/providers/Microsoft.Resources/deployments/lb-1?api-version=2024-03-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (72 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Resources/deployments/lb-1",
  "name": "lb-1",
  "type": "Microsoft.Resources/deployments",
  "properties": {
    "templateHash": "8065488203815070328",
    "parameters": {
      "name": {
        "type": "String",
        "value": "api-lb"
      },
      "location": {
        "type": "String",
        "value": "westeurope"
      }
    },
    "mode": "Incremental",
    "provisioningState": "Succeeded",
    "timestamp": "2026-12-04T04:32:01.004740714Z",
    "duration": "PT0.002009416S",
    "correlationId": "18e182dd-0eca-4735-abb2-9335c2f48c96",
    "providers": [
      {
        "namespace": "Microsoft.Network",
        "resourceTypes": [
          {
            "resourceType": "publicIPAddresses"
          },
          {
            "resourceType": "loadBalancers"
          }
        ]
      }
    ],
    "dependencies": [
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb",
        "resourceType": "Microsoft.Network/loadBalancers",
        "resourceName": "api-lb",
        "dependsOn": [
          {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip",
            "resourceType": "Microsoft.Network/publicIPAddresses",
            "resourceName": "api-lb-pip"
          }
        ]
      }
    ],
    "outputs": {
      "publicIp": {
        "type": "string",
        "value": "20.0.0.4"
      },
      "ruleCount": {
        "type": "int",
        "value": 1
      }
    },
    "outputResources": [
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip"
      },
      {
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb"
      }
    ]
  }
}
```

</details>

**What floci-az doesn't check or model.** A rule pointing at a probe that doesn't exist is accepted
(Azure: `400 InvalidResourceReference`):

<details><summary>Request (78 lines)</summary>

```http
PUT /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
Content-Type: application/json

{
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          }
        }
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool"
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2
        }
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/probes/nope"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true
        }
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22
        }
      }
    ]
  }
}
```

</details>

<details><summary>Response (96 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb",
  "name": "bad-lb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          },
          "privateIPAllocationMethod": "Dynamic",
          "privateIPAddress": "10.0.0.6",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
      }
    ],
    "backendAddressPools": [
      {
        "name": "web-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/backendAddressPools/web-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/probes/http-probe"
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/probes/nope"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/loadBalancingRules/http"
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/inboundNatRules/ssh-vm1"
      }
    ],
    "inboundNatPools": [],
    "outboundRules": [],
    "provisioningState": "Succeeded"
  }
}
```

</details>

All load balancers in the group:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (331 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb",
      "name": "api-lb",
      "type": "Microsoft.Network/loadBalancers",
      "location": "westeurope",
      "sku": {
        "name": "Standard"
      },
      "properties": {
        "frontendIPConfigurations": [
          {
            "name": "fe",
            "properties": {
              "publicIPAddress": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/api-lb-pip"
              },
              "privateIPAllocationMethod": "Dynamic",
              "privateIPAddress": "10.0.0.6",
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/frontendIPConfigurations/fe"
          }
        ],
        "backendAddressPools": [
          {
            "name": "pool",
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/backendAddressPools/pool",
            "properties": {
              "provisioningState": "Succeeded"
            }
          }
        ],
        "probes": [
          {
            "name": "tcp443",
            "properties": {
              "protocol": "Tcp",
              "port": 443,
              "intervalInSeconds": 5,
              "numberOfProbes": 2,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/probes/tcp443"
          }
        ],
        "loadBalancingRules": [
          {
            "name": "https",
            "properties": {
              "frontendIPConfiguration": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/frontendIPConfigurations/fe"
              },
              "backendAddressPool": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/backendAddressPools/pool"
              },
              "probe": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/probes/tcp443"
              },
              "protocol": "Tcp",
              "frontendPort": 443,
              "backendPort": 443,
              "disableOutboundSnat": true,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/api-lb/loadBalancingRules/https"
          }
        ],
        "inboundNatRules": [],
        "inboundNatPools": [],
        "outboundRules": [],
        "provisioningState": "Succeeded"
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb",
      "name": "db-ilb",
      "type": "Microsoft.Network/loadBalancers",
      "location": "westeurope",
      "sku": {
        "name": "Standard"
      },
      "properties": {
        "frontendIPConfigurations": [
          {
            "name": "fe-private",
            "properties": {
              "subnet": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/virtualNetworks/hub/subnets/data"
              },
              "privateIPAllocationMethod": "Static",
              "privateIPAddress": "10.10.2.10",
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb/frontendIPConfigurations/fe-private"
          }
        ],
        "backendAddressPools": [
          {
            "name": "db-pool",
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/db-ilb/backendAddressPools/db-pool",
            "properties": {
              "provisioningState": "Succeeded"
            }
          }
        ],
        "loadBalancingRules": [],
        "probes": [],
        "inboundNatRules": [],
        "inboundNatPools": [],
        "outboundRules": [],
        "provisioningState": "Succeeded"
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb",
      "name": "bad-lb",
      "type": "Microsoft.Network/loadBalancers",
      "location": "westeurope",
      "sku": {
        "name": "Standard",
        "tier": "Regional"
      },
      "properties": {
        "frontendIPConfigurations": [
          {
            "name": "fe-public",
            "properties": {
              "publicIPAddress": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
              },
              "privateIPAllocationMethod": "Dynamic",
              "privateIPAddress": "10.0.0.6",
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
          }
        ],
        "backendAddressPools": [
          {
            "name": "web-pool",
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/backendAddressPools/web-pool",
            "properties": {
              "provisioningState": "Succeeded"
            }
          }
        ],
        "probes": [
          {
            "name": "http-probe",
            "properties": {
              "protocol": "Http",
              "port": 80,
              "requestPath": "/healthz",
              "intervalInSeconds": 5,
              "numberOfProbes": 2,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/probes/http-probe"
          }
        ],
        "loadBalancingRules": [
          {
            "name": "http",
            "properties": {
              "frontendIPConfiguration": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
              },
              "backendAddressPool": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/backendAddressPools/web-pool"
              },
              "probe": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/probes/nope"
              },
              "protocol": "Tcp",
              "frontendPort": 80,
              "backendPort": 8080,
              "enableFloatingIP": false,
              "idleTimeoutInMinutes": 4,
              "loadDistribution": "Default",
              "disableOutboundSnat": true,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/loadBalancingRules/http"
          }
        ],
        "inboundNatRules": [
          {
            "name": "ssh-vm1",
            "properties": {
              "frontendIPConfiguration": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/frontendIPConfigurations/fe-public"
              },
              "protocol": "Tcp",
              "frontendPort": 50001,
              "backendPort": 22,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/bad-lb/inboundNatRules/ssh-vm1"
          }
        ],
        "inboundNatPools": [],
        "outboundRules": [],
        "provisioningState": "Succeeded"
      }
    },
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb",
      "name": "web-lb",
      "type": "Microsoft.Network/loadBalancers",
      "location": "westeurope",
      "sku": {
        "name": "Standard",
        "tier": "Regional"
      },
      "properties": {
        "frontendIPConfigurations": [
          {
            "name": "fe-public",
            "properties": {
              "publicIPAddress": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
              },
              "privateIPAllocationMethod": "Dynamic",
              "privateIPAddress": "10.0.0.6",
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          }
        ],
        "backendAddressPools": [
          {
            "name": "web-pool",
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool",
            "properties": {
              "provisioningState": "Succeeded"
            }
          },
          {
            "name": "api-pool",
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool",
            "properties": {
              "provisioningState": "Succeeded"
            }
          }
        ],
        "probes": [
          {
            "name": "http-probe",
            "properties": {
              "protocol": "Http",
              "port": 80,
              "requestPath": "/healthz",
              "intervalInSeconds": 5,
              "numberOfProbes": 2,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          }
        ],
        "loadBalancingRules": [
          {
            "name": "http",
            "properties": {
              "frontendIPConfiguration": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
              },
              "backendAddressPool": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
              },
              "probe": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
              },
              "protocol": "Tcp",
              "frontendPort": 80,
              "backendPort": 8080,
              "enableFloatingIP": false,
              "idleTimeoutInMinutes": 4,
              "loadDistribution": "Default",
              "disableOutboundSnat": true,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/loadBalancingRules/http"
          }
        ],
        "inboundNatRules": [
          {
            "name": "ssh-vm1",
            "properties": {
              "frontendIPConfiguration": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
              },
              "protocol": "Tcp",
              "frontendPort": 50001,
              "backendPort": 22,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/inboundNatRules/ssh-vm1"
          }
        ],
        "outboundRules": [
          {
            "name": "egress",
            "properties": {
              "frontendIPConfigurations": [
                {
                  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
                }
              ],
              "backendAddressPool": {
                "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
              },
              "protocol": "All",
              "allocatedOutboundPorts": 1024,
              "idleTimeoutInMinutes": 4,
              "provisioningState": "Succeeded"
            },
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/outboundRules/egress"
          }
        ],
        "inboundNatPools": [],
        "provisioningState": "Succeeded"
      }
    }
  ]
}
```

</details>

Deleting a pool that a rule (and a NIC) still use is accepted (Azure refuses while it's
referenced), and the rule then points at nothing:

```http
DELETE /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

```http
HTTP/1.1 200 OK
```

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb?api-version=2024-05-01 HTTP/1.1
Host: 127.0.0.1:4577
Authorization: Bearer $ARM_TOKEN
```

<details><summary>Response (115 lines)</summary>

```http
HTTP/1.1 200 OK
Content-Type: application/json;charset=UTF-8

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb",
  "name": "web-lb",
  "type": "Microsoft.Network/loadBalancers",
  "location": "westeurope",
  "sku": {
    "name": "Standard",
    "tier": "Regional"
  },
  "properties": {
    "frontendIPConfigurations": [
      {
        "name": "fe-public",
        "properties": {
          "publicIPAddress": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/publicIPAddresses/web-lb-pip"
          },
          "privateIPAllocationMethod": "Dynamic",
          "privateIPAddress": "10.0.0.6",
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
      }
    ],
    "backendAddressPools": [
      {
        "name": "api-pool",
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/api-pool",
        "properties": {
          "provisioningState": "Succeeded"
        }
      }
    ],
    "probes": [
      {
        "name": "http-probe",
        "properties": {
          "protocol": "Http",
          "port": 80,
          "requestPath": "/healthz",
          "intervalInSeconds": 5,
          "numberOfProbes": 2,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
      }
    ],
    "loadBalancingRules": [
      {
        "name": "http",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "probe": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/probes/http-probe"
          },
          "protocol": "Tcp",
          "frontendPort": 80,
          "backendPort": 8080,
          "enableFloatingIP": false,
          "idleTimeoutInMinutes": 4,
          "loadDistribution": "Default",
          "disableOutboundSnat": true,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/loadBalancingRules/http"
      }
    ],
    "inboundNatRules": [
      {
        "name": "ssh-vm1",
        "properties": {
          "frontendIPConfiguration": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
          },
          "protocol": "Tcp",
          "frontendPort": 50001,
          "backendPort": 22,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/inboundNatRules/ssh-vm1"
      }
    ],
    "outboundRules": [
      {
        "name": "egress",
        "properties": {
          "frontendIPConfigurations": [
            {
              "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/frontendIPConfigurations/fe-public"
            }
          ],
          "backendAddressPool": {
            "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/backendAddressPools/web-pool"
          },
          "protocol": "All",
          "allocatedOutboundPorts": 1024,
          "idleTimeoutInMinutes": 4,
          "provisioningState": "Succeeded"
        },
        "id": "/subscriptions/00000000-0000-0000-0000-000000000001/resourceGroups/lab/providers/Microsoft.Network/loadBalancers/web-lb/outboundRules/egress"
      }
    ],
    "inboundNatPools": [],
    "provisioningState": "Succeeded"
  }
}
```

</details>

- **A public frontend gets a made-up private IP** (`"privateIPAddress": "10.0.0.6"`). In Azure a
  public frontend has only its public IP.
- **Every public IP got `20.0.0.4`**: `vm1-pip` (§3), `web-lb-pip` and the template's
  `api-lb-pip`. Azure gives each its own address.
- **No traffic and no health checks**: the frontend isn't reachable and probes never run.

Good for testing code that creates and wires load balancers (Terraform `azurerm_lb*`, ARM/Bicep,
SDK calls), including the resource ids that link the parts. For traffic through a load balancer,
use real Azure; for a Kubernetes `type: LoadBalancer` Service locally, the AKS (k3s) cluster in §7
has k3s's own ServiceLB, which gives the Service the node's IP.

## Where floci-az differs from Azure

| Area | Azure | floci-az 0.16.0 (tested) |
|---|---|---|
| App with no service principal | `AADSTS7000229` | gets a token |
| Multi-tenant app | one service principal (and `oid`) per tenant | any tenant id served from the default directory, same `oid` |
| Client secrets | checked | any secret accepted (`validate-client-credentials` to check) |
| User access tokens | `aud` = the resource, `scp` = short names | `aud` = client id, `scp` = full scope URLs |
| Workload Identity assertion | signature and federated credential checked | **anything accepted**, even `alg: none`; the token's `oid` isn't the identity's `principalId` |
| Graph | needs a token with the right permissions | answered with no token |
| ARM | token required, RBAC enforced | no token needed (default `parity: compat`), no RBAC |
| Key Vault data plane | token audience and RBAC/access policy checked | any token accepted (a missing one is `401`) |
| Key Vault properties | `enableRbacAuthorization`, soft delete kept | dropped; `enableSoftDelete` returned `false` |
| Subnets | must be inside the VNet, may not overlap | both accepted |
| Load balancer | balances traffic, runs probes, checks references | ARM state only; a rule may point at a missing probe, an in-use pool can be deleted, pools don't list their NICs, a public frontend gets a made-up private IP |
| Public IP addresses | unique per resource | every public IP got `20.0.0.4` |
| NIC private IP | from the subnet (`.4` first) | `10.0.0.4` whatever the subnet |
| Managed identity in Graph | a service principal (`ManagedIdentity`) with `id` = `principalId` | not linked; any `appId` returns placeholder id `…0010` |
| VM identity | `identity` stored, principal created | echoed by the `PUT`, missing from `GET` |
| AKS | requested version, Azure CNI, node count, OIDC issuer | k3s (1.34), flannel, 1 node, OIDC and Workload Identity dropped |
| Container Apps | running replicas | mocked by default: ARM state only |
| App permissions | admin consent → app role assignment → `roles` claim | stored in `requiredResourceAccess` only; no `appRoleAssignments`, no `roles` claim |
| Directory roles | e.g. Application Administrator | `404` |
| RBAC | assignments enforced | not in 0.16.0; stored only in `main` |

floci-az is good for testing what **your code** does: getting and validating tokens, calling ARM,
Graph and Key Vault, deploying templates, running manifests on a cluster. It can't tell you whether
**Azure** would allow it: identity checks, roles and network rules are mostly not enforced.

## Sources

- floci-az: https://github.com/floci-io/floci-az (docs in `docs/services/`)
- Microsoft identity platform, access tokens: https://learn.microsoft.com/entra/identity-platform/access-tokens
- Azure Instance Metadata Service, managed identity tokens: https://learn.microsoft.com/entra/identity/managed-identities-azure-resources/how-to-use-vm-token
- Key Vault soft delete: https://learn.microsoft.com/azure/key-vault/general/soft-delete-overview
- ARM template deployment What-If: https://learn.microsoft.com/azure/azure-resource-manager/templates/deploy-what-if
- Azure built-in roles: https://learn.microsoft.com/azure/role-based-access-control/built-in-roles
- k3s architecture and packaged components: https://docs.k3s.io/architecture, https://docs.k3s.io/installation/packaged-components
- k3s datastore options (kine, embedded etcd, external DB): https://docs.k3s.io/datastore

