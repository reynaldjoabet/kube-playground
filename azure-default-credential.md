# `DefaultAzureCredential` in Java: what it is for and how it works

`DefaultAzureCredential` is the one credential most Azure SDK samples use. You build it once, hand
it to any client (`BlobServiceClient`, `SecretClient`, ARM clients), and it works out **at runtime**
how to get a token where the code is running: a service principal's secret in CI, a managed
identity on a VM, a Kubernetes service account token on AKS, or the developer's `az login` on a
laptop.

**In short:** an Azure SDK client needs a credential that can fetch a token.
`DefaultAzureCredential` is a chain of nine credentials tried in order: environment variables,
workload identity, managed identity, IntelliJ, VS Code, Azure CLI, PowerShell, azd and the OS
broker **(code)**. The same jar therefore runs as your `az login` on a laptop and as a managed
identity in Azure, with no code change.

This note reads the Java source of `azure-identity` 1.19.0 (with `msal4j` 1.26.0) **(code)** and
runs it in a lab against floci-az, the local Azure emulator **(lab)**. Microsoft's guidance is marked
**(docs)**.

- [azure-identity-flows.md §9](azure-identity-flows.md#9-defaultazurecredential-which-credential-it-picks)
  has the short version: the chain, and one `EnvironmentCredential` run with the full HTTP exchange.
- [workload-identity.md](workload-identity.md) covers the AKS side of `WorkloadIdentityCredential`
  (the webhook, the projected token file).

## Contents

- [1. What it is for](#1-what-it-is-for)
- [2. The options: `DefaultAzureCredentialBuilder`](#2-the-options-defaultazurecredentialbuilder)
- [3. How it works](#3-how-it-works)
- [4. The lab](#4-the-lab)
- [5. What the lab showed, run by run](#5-what-the-lab-showed-run-by-run)
- [6. Using it well](#6-using-it-well)
- [7. Where floci-az differs from Entra](#7-where-floci-az-differs-from-entra)
- [Sources](#sources)

---

## 1. What it is for

Every Azure SDK client takes a `TokenCredential`: an object with one job, "give me an access token
for this scope". `azure-identity` has a class for each way of getting one:

| Credential | Gets a token by | Typical place |
|---|---|---|
| `ClientSecretCredential`, `ClientCertificateCredential` | client credentials grant with a secret or certificate | CI, on-premises servers |
| `WorkloadIdentityCredential` | client credentials grant with a Kubernetes service account token as the client assertion | AKS Pods |
| `ManagedIdentityCredential` | a GET to the platform's local identity endpoint (IMDS, or App Service's `IDENTITY_ENDPOINT`) | VMs, App Service, Functions, Container Apps |
| `AzureCliCredential` | running `az account get-access-token` | a developer laptop |

If the code picks one of these, it only works in that one place. `DefaultAzureCredential` is a
**chain** of them: it tries each in a fixed order and uses the first that can produce a token. The
same jar then runs as the developer on a laptop and as a managed identity in Azure, with no code
change and no `if (prod)`.

The cost is that the identity is decided by the environment, not by the code. The same call can run
as a user with broad rights on a laptop and as an identity with narrow rights in Azure (see
[§9](azure-identity-flows.md#9-defaultazurecredential-which-credential-it-picks)), and a stray
environment variable can change which identity is used ([§5.5](#55-the-azure_client_id-trap)).

```java
// The whole API, in the usual case
TokenCredential credential = new DefaultAzureCredentialBuilder().build();
SecretClient secrets = new SecretClientBuilder()
    .vaultUrl("https://orders-kv.vault.azure.net")
    .credential(credential)
    .buildClient();
```

## 2. The options: `DefaultAzureCredentialBuilder`

.NET has a `DefaultAzureCredentialOptions` class; **Java has no options class**. The builder is the
options. Every setting below is a builder method, and several have an environment variable that is
read when the method isn't called **(code)**.

| Builder method | What it does | If not called |
|---|---|---|
| `tenantId(String)` | tenant for the developer-tool credentials (IntelliJ, VS Code, Azure CLI, PowerShell, azd, broker) and for workload identity | `AZURE_TENANT_ID` |
| `managedIdentityClientId(String)` | which user-assigned managed identity to ask IMDS for; also the client id for workload identity unless `workloadIdentityClientId` is set | **`AZURE_CLIENT_ID`** |
| `managedIdentityResourceId(String)` | the same, by the identity's ARM resource id; setting both is an error at `build()` | none (system-assigned) |
| `workloadIdentityClientId(String)` | client id for `WorkloadIdentityCredential` only | `managedIdentityClientId`, then `AZURE_CLIENT_ID` |
| `authorityHost(String)` | the Entra host, for sovereign clouds (`AzureAuthorityHosts.AZURE_GOVERNMENT`…) | `AZURE_AUTHORITY_HOST`, else `https://login.microsoftonline.com/` |
| `additionallyAllowedTenants(String...)` | tenants other than `tenantId` that a token may be requested for (`*` = any) | `AZURE_ADDITIONALLY_ALLOWED_TENANTS` |
| `credentialProcessTimeout(Duration)` | how long to wait for `az`, `azd` or `pwsh` | 10 seconds |
| `disableInstanceDiscovery()` | skip MSAL's check of the authority host with `login.microsoftonline.com`; for private clouds, Azure Stack and emulators | discovery on |
| `requireEnvVars(AzureIdentityEnvVars...)` | fail at `build()` if any of these variables is missing (new in 1.19) | no check |
| `executorService(ExecutorService)` | the thread pool MSAL uses for its blocking work | MSAL's default |
| `intelliJKeePassDatabasePath(String)` | deprecated; ignored by the current IntelliJ credential | |

Inherited from `CredentialBuilderBase`, the same on every credential builder: `httpClient`,
`httpPipeline`, `proxyOptions`, `retryOptions`/`retryPolicy`/`maxRetry`/`retryTimeout`,
`httpLogOptions`, `addPolicy`, `clientOptions`, `configuration` (read variables from a
`Configuration` object instead of the process environment) and `enableAccountIdentifierLogging`
(log the `appid`, `tid`, `upn` and `oid` of each token, for debugging which identity answered).

Two environment variables have no builder method:

- **`AZURE_TOKEN_CREDENTIALS`** picks the chain: `prod`, `dev`, or one credential's class name,
  case-insensitive. Anything else fails at `build()`.
- **`AZURE_POD_IDENTITY_AUTHORITY_HOST`** moves the IMDS address away from `169.254.169.254`. Both
  azure-identity's probe and MSAL4J's token request use it. The lab uses it to put floci-az where
  IMDS would be.

**There are no `exclude…` methods in Java.** .NET's options have `ExcludeAzureCliCredential` and
the like **(docs)**. In Java you narrow the chain with `AZURE_TOKEN_CREDENTIALS`, or build your own
with `ChainedTokenCredentialBuilder`.

## 3. How it works

### 3.1 `build()`: deciding the chain once

`DefaultAzureCredentialBuilder.build()` **(code, trimmed)**:

```java
public DefaultAzureCredential build() {
    loadFallbackValuesFromEnvironment();            // tenantId ← AZURE_TENANT_ID,
                                                    // managedIdentityClientId ← AZURE_CLIENT_ID
    if (managedIdentityClientId != null && managedIdentityResourceId != null) {
        throw new IllegalStateException(
            "Only one of managedIdentityClientId and managedIdentityResourceId can be specified.");
    }
    // requireEnvVars: throw IllegalStateException listing the missing variables
    ...
    return new DefaultAzureCredential(getCredentialsChain());
}

private ArrayList<TokenCredential> getCredentialsChain() {
    String selectedCredential = configuration.get("AZURE_TOKEN_CREDENTIALS");
    if (!CoreUtils.isNullOrEmpty(selectedCredential)) {
        // "prod" → addProdCredentials, "dev" → addDevCredentials,
        // "managedidentitycredential" → just that one, ... ; anything else → IllegalArgumentException
    }
    addProdCredentials(credentials);   // Environment, WorkloadIdentity, ManagedIdentity
    addDevCredentials(credentials);    // IntelliJ, VisualStudioCode, AzureCli, AzurePowerShell,
    return credentials;                // AzureDeveloperCli, Broker
}
```

The constructor also calls `identityClientOptions.setChained(true)`. That flag changes how the
credentials inside report errors ([§3.3](#33-chained-mode-what-counts-as-unavailable)).

The variables are read **once, at `build()`**. Setting `AZURE_CLIENT_ID` after the credential was
built changes nothing; most apps build it once at startup.

### 3.2 `getToken()`: the four rules of the chain

`DefaultAzureCredential` is a `ChainedTokenCredential` with one extra flag. The whole class
**(code)**:

```java
public final class DefaultAzureCredential extends ChainedTokenCredential {
    DefaultAzureCredential(List<TokenCredential> tokenCredentials) {
        super(tokenCredentials);
        this.enableUseCachedWorkingCredential();
    }
}
```

And `ChainedTokenCredential.getTokenSync` **(code, trimmed)**:

```java
if (selectedCredential.get() != null && useCachedWorkingCredential) {
    try {
        return selectedCredential.get().getTokenSync(request);          // only the remembered one
    } catch (Exception e) {
        handleExceptionSync(e, ...);                                     // no fallback to the rest
    }
} else {
    for (TokenCredential credential : credentials) {
        try {
            AccessToken accessToken = credential.getTokenSync(request);
            selectedCredential.set(credential);                          // remember the winner
            return accessToken;
        } catch (Exception e) {
            handleExceptionSync(e, credential, exceptions, ...);
        }
    }
}
// all unavailable: one CredentialUnavailableException joining every message

private void handleExceptionSync(Exception e, ...) {
    if (e.getClass() != CredentialUnavailableException.class) {
        throw new ClientAuthenticationException(getCredUnavailableMessage(...), null, e);  // stop
    }
    exceptions.add((CredentialUnavailableException) e);                                   // next
}
```

So:

1. **In order, one at a time.** The chain stops at the first credential that returns a token.
2. **Only "unavailable" moves on.** A credential that throws `CredentialUnavailableException` ("I
   can't work here") passes to the next one. Any other error ("I tried and Entra said no") ends the
   whole chain with `ClientAuthenticationException`.
3. **The winner is remembered.** After the first success, every later `getToken` goes straight to
   that credential, for any scope. The log line changes from "Attempted credential X returns a
   token" to "Returning token from cached credential X".
4. **No second search.** If the remembered credential later fails, the chain does **not** try the
   others again; the error is thrown. Only a new `DefaultAzureCredential` searches again.

`DefaultAzureCredential` keeps no tokens of its own. Caching is inside each credential: MSAL's
in-memory cache for the client-credential and managed identity ones; none for `az`, which is run
again on every call (the token cache is the CLI's own).

### 3.3 Chained mode: what counts as "unavailable"

Rule 2 makes the type of exception decisive, and `setChained(true)` changes it:

| Credential | Unavailable (chain moves on) when | Otherwise |
|---|---|---|
| `EnvironmentCredential` | the variables don't add up to one of its three cases | the inner credential's error **stops the chain**: a wrong secret is not "unavailable" |
| `WorkloadIdentityCredential` | any of tenant id, client id, `AZURE_FEDERATED_TOKEN_FILE` or authority host is missing | an Entra error stops the chain |
| `ManagedIdentityCredential` | no platform detected; IMDS probe gets no HTTP response within 1 s; MSAL says the identity is unavailable (IMDS's "Identity not found") | other errors stop the chain |
| IntelliJ, VS Code, Azure CLI, PowerShell, azd | **any error**: in chained mode every failure is turned into `CredentialUnavailableException` | (only outside a chain do they throw the real error) |
| `BrokerCredential` | the `azure-identity-broker` dependency is missing | |

From `AzureCliCredential.getTokenSync` **(code)**:

```java
} catch (Exception e) {
    if (identityClient.getIdentityClientOptions().isChained()) {
        throw new CredentialUnavailableException(e.getMessage(), e);
    } else {
        throw e;
    }
}
```

### 3.4 What each credential looks for

| # | Credential | Reads | Does |
|---|---|---|---|
| 1 | `EnvironmentCredential` | `AZURE_CLIENT_ID` + `AZURE_TENANT_ID` + `AZURE_CLIENT_SECRET` → `ClientSecretCredential`; else `+ AZURE_CLIENT_CERTIFICATE_PATH` (and `_PASSWORD`, `AZURE_CLIENT_SEND_CERTIFICATE_CHAIN`) → `ClientCertificateCredential`; else `AZURE_USERNAME` + `AZURE_PASSWORD` → `UsernamePasswordCredential` (deprecated: no MFA) | client credentials (or password) grant to `{authority}/{tenant}/oauth2/v2.0/token` |
| 2 | `WorkloadIdentityCredential` | `AZURE_TENANT_ID`, client id ([§2](#2-the-options-defaultazurecredentialbuilder)), `AZURE_FEDERATED_TOKEN_FILE`, `AZURE_AUTHORITY_HOST` | reads the file, sends it as `client_assertion` in a client credentials grant |
| 3 | `ManagedIdentityCredential` | the platform's variables, checked by MSAL4J in this order: `IDENTITY_ENDPOINT` + `IDENTITY_HEADER` (+ `IDENTITY_SERVER_THUMBPRINT` → Service Fabric, else App Service); `MSI_ENDPOINT` → Cloud Shell; `IDENTITY_ENDPOINT` + `IMDS_ENDPOINT` → Azure Arc; none → **IMDS** | a GET to that endpoint; for IMDS, first a 1-second probe |
| 4 | `IntelliJCredential` | the Azure Toolkit for IntelliJ's sign-in, in the OS keychain (macOS Keychain service `Microsoft.Developer.IdentityService`) | refresh token from the toolkit's cache |
| 5 | `VisualStudioCodeCredential` | the Azure Resources extension's sign-in; needs `azure-identity-broker` in 1.19 | through the broker |
| 6 | `AzureCliCredential` | `az` on `PATH` | `/bin/sh -c "az account get-access-token --output json --resource …"`, from `/bin` |
| 7 | `AzurePowerShellCredential` | `pwsh` (or `powershell`) with Az.Accounts | `Get-AzAccessToken` |
| 8 | `AzureDeveloperCliCredential` | `azd` on `PATH` | `azd auth token --output json --no-prompt --scope …` |
| 9 | `BrokerCredential` | `azure-identity-broker` (WAM on Windows) | the OS's account broker; can't be chosen with `AZURE_TOKEN_CREDENTIALS` |

The IMDS probe, from `IdentityClient.checkIMDSAvailable` **(code)**:

```java
URL url = getUrl(endpoint + "?api-version=2018-02-01");   // http://169.254.169.254/metadata/identity/oauth2/token
connection.setConnectTimeout(IMDS_PROBE_TIMEOUT_MILLIS);  // 1000
connection.setReadTimeout(IMDS_PROBE_TIMEOUT_MILLIS);
// A TCP connection alone does not establish that IMDS can respond to HTTP requests.
if (connection.getResponseCode() == -1) { throw ... }     // any HTTP status at all = "IMDS is here"
```

It only runs when the credential is in a chain, MSAL found no other platform (`DEFAULT_TO_IMDS`),
and `AZURE_TOKEN_CREDENTIALS` isn't `ManagedIdentityCredential`. It exists so a laptop doesn't
wait for MSAL's IMDS retries to give up before the chain reaches `az`.

## 4. The lab

**Why a container.** On a Mac, `IntelliJCredential` reads the macOS Keychain and
`VisualStudioCodeCredential` reads `~/Library/Application Support/Code`, and `AzureCliCredential`
would run the real `az` with your real sign-in. So the Java program runs in a Linux container
(`eclipse-temurin:25-jdk`) with only the variables each run passes, an empty `user.home`, and no
Azure tools on `PATH` unless a run adds the fake `az`.

| Container | Image | Role |
|---|---|---|
| `floci-az-dac` | `floci/floci-az:nightly` (`nightly-11222026`) | Entra token endpoint, IMDS (`/metadata/identity/oauth2/token`), App Service MSI (`/msi/token`); seed file with the `orders-worker` app (secret `orders-worker-secret-dev-only`); TLS on |
| `dac-proxy` | `python:3.12-slim` | the HTTPS logging proxy on `127.0.0.1:4578` → `floci-az-dac:4577`; writes every exchange to a file |
| (one per run) | `eclipse-temurin:25-jdk` | the program, sharing `dac-proxy`'s network, so `https://127.0.0.1:4578` reaches the proxy and the certificate matches |

Libraries: `azure-identity` 1.19.0, `msal4j` 1.26.0, `azure-core` 1.61.0,
`azure-core-http-jdk-httpclient` 1.0.4, no SLF4J binding, so azure-core's own logger prints to
stderr at `AZURE_LOG_LEVEL=info`.

The program builds the credential from command-line options, prints the chain it built (read from
`ChainedTokenCredential`'s private `credentials` list) and asks for tokens:

```java
DefaultAzureCredentialBuilder b = new DefaultAzureCredentialBuilder();
for (int i = 1; i < a.length; i++) {
    String[] kv = a[i].contains("=") ? a[i].split("=", 2) : new String[] {a[i], ""};
    switch (kv[0]) {
        case "tenantId" -> b.tenantId(kv[1]);
        case "managedIdentityClientId" -> b.managedIdentityClientId(kv[1]);
        case "managedIdentityResourceId" -> b.managedIdentityResourceId(kv[1]);
        case "workloadIdentityClientId" -> b.workloadIdentityClientId(kv[1]);
        case "requireEnvVars" -> b.requireEnvVars(Arrays.stream(kv[1].split(","))
            .map(AzureIdentityEnvVars::fromString).toArray(AzureIdentityEnvVars[]::new));
        case "disableInstanceDiscovery" -> b.disableInstanceDiscovery();
        case "credentialProcessTimeout" -> b.credentialProcessTimeout(java.time.Duration.parse(kv[1]));
        default -> { }
    }
}
DefaultAzureCredential c = b.build();
System.out.println("chain: " + String.join(" -> ", chain(c)));
switch (mode) {
    case "twice" -> { get(c, ARM); get(c, ARM); get(c, VAULT); }   // ARM, ARM again, then Key Vault
    case "cli-breaks" -> { get(c, ARM); get(c, ARM); }
    case "chain-only" -> { }
    default -> get(c, ARM);                                         // https://management.azure.com/.default
}
```

`get` calls `getTokenSync`, times it, and prints the token's `aud`, `oid`, `appid`/`azp` and `sub`,
or the exception's class and message. Each run is started like this, with the run's variables as
`-e` flags:

```sh
docker run --rm --network container:dac-proxy -v "$LAB":/w -w /w \
  -e AZURE_LOG_LEVEL=info -e AZURE_TENANT_ID=... \
  eclipse-temurin:25-jdk java --enable-native-access=ALL-UNNAMED -Duser.home=/w/home \
  -Djavax.net.ssl.trustStore=trust.p12 -Djavax.net.ssl.trustStorePassword=changeit \
  -cp 'out:lib/*' Dac <mode> [builder options]
```

HTTP exchanges are shown as the proxy logged them, minus `Content-Length` and `Connection`. Raw
JWTs are cut to their first characters because each is decoded below it. The SDK's `User-Agent`
also carries the OS name and kernel version after the Java version; those are removed, as is
MSAL's `x-client-OS` header.

## 5. What the lab showed, run by run

### 5.1 Nothing configured: every credential is unavailable

No variables at all **(lab)**:

```text
chain: EnvironmentCredential -> WorkloadIdentityCredential -> ManagedIdentityCredential -> IntelliJCredential -> VisualStudioCodeCredential -> AzureCliCredential -> AzurePowerShellCredential -> AzureDeveloperCliCredential -> BrokerCredential
05:12:48.583 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential EnvironmentCredential is unavailable.
05:12:48.583 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential WorkloadIdentityCredential is unavailable.
05:12:48.647 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential ManagedIdentityCredential is unavailable.
05:12:48.682 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential IntelliJCredential is unavailable.
05:12:48.683 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential VisualStudioCodeCredential is unavailable.
05:12:48.685 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential AzureCliCredential is unavailable.
05:12:48.710 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential AzurePowerShellCredential is unavailable.
05:12:48.712 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential AzureDeveloperCliCredential is unavailable.
05:12:48.713 [ERROR] BrokerCredential - azure-identity-broker dependency is not available. Ensure you have azure-identity-broker dependency added to your application. To mitigate this issue, refer to http://aka.ms/azsdk/java/identity/dacbrokerauth/troubleshoot
05:12:48.713 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential BrokerCredential is unavailable.
getToken(https://management.azure.com/.default) -> CredentialUnavailableException after 136 ms
```

The exception's message joins every credential's reason, one per line:

```text
EnvironmentCredential authentication unavailable. Environment variables are not fully configured.To mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azsdk/java/identity/environmentcredential/troubleshoot
WorkloadIdentityCredential authentication unavailable. The workload options are not fully configured. See the troubleshooting guide for more information. https://aka.ms/azsdk/java/identity/workloadidentitycredential/troubleshoot
ManagedIdentityCredential authentication unavailable. No response received from the IMDS endpoint, Connection refused (connect failed).
IntelliJ authentication not available. Please login with the Azure Toolkit for IntelliJ. You may also need to upgrade to a newer version of the Azure Toolkit for IntelliJ. This authentication is supported on version 3.53 and higher. Please see https://aka.ms/azsdk/java/identity/intellijcredential/troubleshoot for more information.
Visual Studio Code Authentication is not available. Ensure you have azure-identity-broker dependency added to your application. Then ensure, you have signed into Azure via VS Code and have Azure Resources Extension installed in VS Code. For more details, refer to https://aka.ms/azsdk/java/identity/vscodecredential/troubleshoot
AzureCliCredential authentication unavailable. Azure CLI not installed.To mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azsdk/java/identity/azclicredential/troubleshoot
Encountered error when deserializing response from Azure Power Shell.
AzureDeveloperCliCredential authentication unavailable. Azure Developer CLI not installed.To mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azsdk/java/identity/azdevclicredential/troubleshoot
azure-identity-broker dependency is not available. Ensure you have azure-identity-broker dependency added to your application. To mitigate this issue, refer to http://aka.ms/azsdk/java/identity/dacbrokerauth/troubleshootTo mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azure-identity-java-default-azure-credential-troubleshoot
```

- **This message is the first thing to read when the chain fails.** Each line says why one
  credential passed.
- **The IMDS probe failed at once** ("Connection refused"): Docker refuses `169.254.169.254`
  straight away. Where the address is silently dropped, the probe waits the full second
  ([§5.4](#54-managed-identity-through-imds-the-probe-then-the-token)).
- **PowerShell's line is misleading.** `pwsh` isn't installed, but the message talks about
  deserializing a response.
- **VS Code sign-in needs `azure-identity-broker`** in 1.19; without it the credential is always
  unavailable.

### 5.2 `EnvironmentCredential`, and the remembered credential

`AZURE_TENANT_ID`, `AZURE_CLIENT_ID=b1111111-…-00000000000b`, `AZURE_CLIENT_SECRET`,
`AZURE_AUTHORITY_HOST=https://127.0.0.1:4578`, option `disableInstanceDiscovery`, mode `twice`
**(lab)**:

```text
05:12:52.714 [INFO] EnvironmentCredential - Azure Identity => EnvironmentCredential invoking ClientSecretCredential
05:12:54.163 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential EnvironmentCredential returns a token
getToken(https://management.azure.com/.default) -> token in 1382 ms, aud=https://management.azure.com oid=b0000000-0000-0000-0000-00000000000b azp=b1111111-0000-0000-0000-00000000000b sub=b0000000-0000-0000-0000-00000000000b tid=00000000-0000-0000-0000-000000000002
05:12:55.264 [INFO] ChainedTokenCredential - Azure Identity => Returning token from cached credential EnvironmentCredential
getToken(https://management.azure.com/.default) -> token in 1100 ms, aud=https://management.azure.com oid=b0000000-0000-0000-0000-00000000000b ...
05:12:56.591 [INFO] ChainedTokenCredential - Azure Identity => Returning token from cached credential EnvironmentCredential
getToken(https://vault.azure.net/.default) -> token in 1326 ms, aud=openid oid=b0000000-0000-0000-0000-00000000000b ...
```

- **The first call** went through the chain, and `EnvironmentCredential` answered with
  `ClientSecretCredential`. One POST to `/{tenant}/oauth2/v2.0/token` with
  `grant_type=client_credentials`; the full exchange is in
  [azure-identity-flows.md §9](azure-identity-flows.md#9-defaultazurecredential-which-credential-it-picks).
- **The second and third calls**, one for a different scope, went straight to the remembered
  credential ("Returning token from cached credential").
- **No token cache hit.** With `AZURE_LOG_LEVEL=verbose`, azure-identity logged "Token not found in
  the MSAL cache." before every call, and the proxy logged three POSTs. With real Entra the second
  ARM call should come from MSAL's cache **(docs)**; why it didn't here is listed in
  [untested-claims.md](untested-claims.md).
- **`aud=openid` on the Key Vault token** is floci-az: MSAL sent
  `scope=openid profile offline_access https://vault.azure.net/.default`, and floci-az took the
  first scope as the audience.

**Without `disableInstanceDiscovery()` the first call took 11 seconds.** Before using a
non-Microsoft authority host, MSAL asks Microsoft to validate it
(`GET https://login.microsoftonline.com/common/discovery/instance`, from MSAL4J's
`AadInstanceDiscoveryProvider` **(code)**). In the lab the
JVM trusts only the proxy's certificate, so that call failed the TLS handshake (`PKIX path building
failed`), azure-core retried it three times, and MSAL then carried on. With the default
`login.microsoftonline.com` host the check isn't needed. With Azure Stack, a private cloud or an emulator, set
`disableInstanceDiscovery()`.

### 5.3 A wrong secret stops the chain

The same variables with `AZURE_CLIENT_SECRET=wrong`, and IMDS reachable
(`AZURE_POD_IDENTITY_AUTHORITY_HOST`) **(lab)**:

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1

grant_type=client_credentials
&client_info=1
&scope=https://management.azure.com/.default openid profile offline_access
&client_id=b1111111-0000-0000-0000-00000000000b
&client_secret=wrong
```

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/json

{"error":"invalid_client","error_description":"AADSTS7000215: Invalid client secret provided. Ensure the secret being sent in the request is the client secret value, not the client secret ID, for a secret added to app 'b1111111-0000-0000-0000-00000000000b'. ..."}
```

```text
getToken(https://management.azure.com/.default) -> ClientAuthenticationException after 1630 ms
DefaultAzureCredential authentication failed. ---> EnvironmentCredential authentication failed. Error Details: java.util.concurrent.ExecutionException: com.microsoft.aad.msal4j.MsalServiceException: AADSTS7000215: Invalid client secret provided. Ensure the secret being sent in the request is the client secret value, not the client secret ID, for a secret added to app 'b1111111-0000-0000-0000-00000000000b'.
Trace ID: 81c0cd51-7be2-469e-a14e-087dca4be3f0
Correlation ID: fe7d66ec-ea27-4d67-b87a-c89fa9df74ec
Timestamp: 2026-12-04 05:12:51Z
```

That was the only request. IMDS was reachable and would have given a token, but it was never
asked: the exception was a `ClientAuthenticationException`, not "unavailable" (rule 2). An
expired secret left in the environment of an Azure VM therefore breaks the app, even though the
VM's managed identity would work.

### 5.4 Managed identity through IMDS: the probe, then the token

Only `AZURE_POD_IDENTITY_AUTHORITY_HOST=https://127.0.0.1:4578` set, which is what a VM looks like
to the SDK, with floci-az standing in for `169.254.169.254` **(lab)**:

```text
05:09:51.774 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential EnvironmentCredential is unavailable.
05:09:51.774 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential WorkloadIdentityCredential is unavailable.
05:09:52.380 [INFO] ManagedIdentityCredential - Azure Identity => Managed Identity environment: Managed Identity
05:09:52.381 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential ManagedIdentityCredential returns a token
getToken(https://management.azure.com/.default) -> token in 613 ms, aud=https://management.azure.com oid=f5528150-ce5d-37e8-9d62-bc2486f9a0dc appid=1f2dfd60-9779-3f8a-bbcf-bf7b2cc9e0d5 ...
```

Two requests. First the probe, from plain `HttpURLConnection`, with no `Metadata` header:

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01 HTTP/1.1
User-Agent: Java/25.0.5
Host: 127.0.0.1:4578
Accept: */*
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
Www-Authenticate: Basic realm="managed-identity"

{"error":"invalid_request","error_description":"Required metadata header not specified"}
```

A 400 is a response, so IMDS counts as present. Then MSAL4J's real request:

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01&resource=https%3A%2F%2Fmanagement.azure.com HTTP/1.1
Host: 127.0.0.1:4578
Metadata: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5)
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-client-request-id: 919cad24-de96-4608-b976-b72ef8248e87
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUz…",
  "client_id": "1f2dfd60-9779-3f8a-bbcf-bf7b2cc9e0d5",
  "expires_in": "3599",
  "expires_on": "1796364591",
  "ext_expires_in": "3599",
  "not_before": "1796360992",
  "resource": "https://management.azure.com",
  "token_type": "Bearer"
}
```

The `access_token`, decoded:

```json
{"typ": "JWT", "alg": "RS256", "kid": "1iXLJU6tVgxl-uFRmk4v4hzu"}
{
  "iss": "https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/",
  "sub": "f5528150-ce5d-37e8-9d62-bc2486f9a0dc",
  "aud": "https://management.azure.com",
  "exp": 1796364591,
  "iat": 1796360992,
  "nbf": 1796360992,
  "oid": "f5528150-ce5d-37e8-9d62-bc2486f9a0dc",
  "tid": "00000000-0000-0000-0000-000000000002",
  "ver": "1.0",
  "appid": "1f2dfd60-9779-3f8a-bbcf-bf7b2cc9e0d5",
  "idtyp": "app",
  "xms_mirid": "/subscriptions/00000000-0000-0000-0000-000000000001",
  "uti": "OT_kPBH9BZ5fA04xF7LVbw"
}
```

- **The scope became a resource.** `https://management.azure.com/.default` was sent as
  `resource=https://management.azure.com`: IMDS speaks the v1 protocol.
- **No client id was sent, so this is the system-assigned identity.** `xms_mirid` names the
  identity's resource; on real Azure it is the VM's resource id, not just the subscription.

**When nothing answers, the probe costs one second.** With
`AZURE_POD_IDENTITY_AUTHORITY_HOST=http://10.255.255.1` (an address that drops packets) and
`AZURE_TOKEN_CREDENTIALS=prod` **(lab)**:

```text
05:12:14.236 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential WorkloadIdentityCredential is unavailable.
05:12:15.324 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential ManagedIdentityCredential is unavailable.
getToken(https://management.azure.com/.default) -> CredentialUnavailableException after 1093 ms
...
ManagedIdentityCredential authentication unavailable. No response received from the IMDS endpoint, Connect timed out.
```

**With `AZURE_TOKEN_CREDENTIALS=ManagedIdentityCredential` there is no probe.** The same IMDS run
logged only the token GET: when managed identity is the only choice, the SDK has nothing to save
time for.

### 5.5 The `AZURE_CLIENT_ID` trap

`AZURE_CLIENT_ID=d91c2423-43dc-4890-80bf-38db5afa9dc2` and nothing else from
`EnvironmentCredential`'s set, IMDS reachable **(lab)**:

```text
05:09:49.930 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential EnvironmentCredential is unavailable.
05:09:49.930 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential WorkloadIdentityCredential is unavailable.
05:09:49.949 [INFO] ManagedIdentityCredential - User-assigned Managed Identity ID: d91c2423-43dc-4890-80bf-38db5afa9dc2
05:09:50.351 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential ManagedIdentityCredential is unavailable.
...
getToken(https://management.azure.com/.default) -> CredentialUnavailableException after 476 ms
```

```http
GET /metadata/identity/oauth2/token?api-version=2018-02-01&resource=https%3A%2F%2Fmanagement.azure.com&client_id=d91c2423-43dc-4890-80bf-38db5afa9dc2 HTTP/1.1
Host: 127.0.0.1:4578
Metadata: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5)
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-client-request-id: 2306d7f6-323b-4989-bd3c-a6a1577d2da9
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
Www-Authenticate: Basic realm="managed-identity"

{"error":"invalid_request","error_description":"Identity not found"}
```

`AZURE_CLIENT_ID` is read three times: by `EnvironmentCredential` (the app's id), by
`WorkloadIdentityCredential`, and, through `loadFallbackValuesFromEnvironment`, as
**`managedIdentityClientId`**. A VM whose system-assigned identity works stops getting tokens as
soon as someone sets `AZURE_CLIENT_ID` for another reason: IMDS is then asked for a user-assigned
identity that isn't attached. Calling `managedIdentityClientId(...)` on the builder wins over the
variable; a run with `AZURE_CLIENT_ID=from-env` and `managedIdentityClientId=from-builder` sent
`client_id=from-builder`.

### 5.6 App Service: no probe, a different endpoint

`IDENTITY_ENDPOINT=https://127.0.0.1:4578/msi/token` and `IDENTITY_HEADER=floci-az-msi-secret`, as
App Service, Functions and Container Apps set them **(lab)**. One request, no probe, because MSAL
found a platform:

```http
GET /msi/token?api-version=2019-08-01&resource=https%3A%2F%2Fmanagement.azure.com HTTP/1.1
Host: 127.0.0.1:4578
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5)
X-IDENTITY-HEADER: floci-az-msi-secret
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUz…",
  "client_id": "1f2dfd60-9779-3f8a-bbcf-bf7b2cc9e0d5",
  "expires_in": "3599",
  "expires_on": "1796364595",
  "resource": "https://management.azure.com",
  "token_type": "Bearer"
}
```

The token's claims were the same identity as in §5.4. The differences from IMDS: the address comes
from `IDENTITY_ENDPOINT`, the API version is `2019-08-01`, and the secret `X-IDENTITY-HEADER`
replaces `Metadata: true`. The header value is a per-app secret, so another process on the same
host can't ask for the token.

### 5.7 Workload identity: a token file instead of a secret

`AZURE_TENANT_ID`, `AZURE_CLIENT_ID=b1111111-…-00000000000b`,
`AZURE_FEDERATED_TOKEN_FILE=/w/sa-token`, `AZURE_AUTHORITY_HOST`, option `disableInstanceDiscovery`
**(lab)**. The file held a Kubernetes-style service account token made for the lab:

```json
{"alg":"RS256","kid":"lab"}
{
  "iss": "https://oidc.lab.local/",
  "sub": "system:serviceaccount:orders:orders-api",
  "aud": ["api://AzureADTokenExchange"],
  "iat": 1796361099,
  "nbf": 1796361099,
  "exp": 1796364699
}
```

```http
POST /00000000-0000-0000-0000-000000000002/oauth2/v2.0/token HTTP/1.1
Host: 127.0.0.1:4578
client-request-id: 8773d738-de62-4ef9-9431-08a8687272a7
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
return-client-request-id: true
User-Agent: azsdk-java-azure-identity/1.19.0 (25.0.5)
x-client-current-telemetry: 5|800,0,,0,0|
x-client-last-telemetry: 5|0|800,d6023c21-c869-4c53-8471-9e45a5825eb5||
x-client-SKU: MSAL.Java
x-client-VER: 1.26.0
x-ms-lib-capability: retry-after, h429

grant_type=client_credentials
&client_info=1
&scope=https://management.azure.com/.default openid profile offline_access
&client_id=b1111111-0000-0000-0000-00000000000b
&client_assertion=eyJhbGciOiJSUzI1NiIsImtpZCI6ImxhYiJ9.eyJpc3MiOiJodHRwczovL29pZGMubGFiLmxvY2FsLyIsInN1YiI6InN5c3RlbTpzZXJ2aWNlYWNjb3VudDpvcmRlcnM6b3JkZXJzLWFwaSIsImF1ZCI6WyJhcGk6Ly9BenVyZUFEVG9rZW5FeGNoYW5nZSJdLCJpYXQiOjE3OTYzNjEwOTksIm5iZiI6MTc5NjM2MTA5OSwiZXhwIjoxNzk2MzY0Njk5fQ.c2ln
&client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{"token_type": "Bearer", "expires_in": 3599, "ext_expires_in": 3599, "access_token": "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUz…"}
```

The token: `iss` `https://127.0.0.1:4578/00000000-0000-0000-0000-000000000002/v2.0`, `oid` and
`sub` `b0000000-…-00000000000b`, `azp` `b1111111-…-00000000000b`, `aud`
`https://management.azure.com`.

It is the same grant as a client secret, with the file's contents as `client_assertion`. The
credential gives MSAL a callback that reads the file (`() -> readFederatedTokenFromFile(path)`)
instead of reading it once at startup, so the kubelet's rotation of the projected token is picked
up **(code)**. **floci-az accepted this token without checking it**:
the signature is the three bytes `sig`, and no federated credential was set up. Entra would fetch
the issuer's keys from `https://oidc.lab.local/.well-known/openid-configuration`, verify the
signature, and match `iss`, `sub` and `aud` against a federated credential on the app or managed
identity ([workload-identity.md](workload-identity.md)).

### 5.8 Azure CLI: what the SDK runs, and what happens when it stops working

A fake `az` first on `PATH` records its arguments and working directory and prints the JSON that
`az account get-access-token` prints, with a token issued to Alice **(lab)**:

```sh
#!/bin/sh
echo "argv: $*" >> /w/log/az-calls.txt
echo "cwd: $(pwd)" >> /w/log/az-calls.txt
# ... after AZ_FAIL_AFTER calls: print the CLI's "Please run 'az login'" error and exit 1
cat <<JSON
{
  "accessToken": "$(cat /w/alice-arm.jwt)",
  "expiresOn": "2026-12-04 07:10:00.000000",
  "expires_on": 1796368200,
  "subscription": "00000000-0000-0000-0000-000000000001",
  "tenant": "00000000-0000-0000-0000-000000000002",
  "tokenType": "Bearer"
}
JSON
```

Two runs, the second with option `tenantId=00000000-0000-0000-0000-000000000002`. Both returned
Alice's token (`oid=11111111-aaaa-…-000000000001`) after the three production credentials were
unavailable, and `az` was called like this:

```text
argv: account get-access-token --output json --resource https://management.azure.com
cwd: /usr/bin
argv: account get-access-token --output json --resource https://management.azure.com --tenant 00000000-0000-0000-0000-000000000002
cwd: /usr/bin
```

- **The scope becomes `--resource`**, with `/.default` removed.
- **`tenantId` becomes `--tenant`.**
- **The working directory** is `/bin` in the code (`%SystemRoot%\system32` on Windows), not the
  app's directory; in this image `/bin` links to `/usr/bin`. The command goes through
  `/bin/sh -c`, so `az` is found on `PATH` like in a shell.
- **The token is the developer's.** A laptop run with `DefaultAzureCredential` acts as you, with
  your rights, not as the app's identity.

Then mode `cli-breaks` with `AZ_FAIL_AFTER=1`: the first `az` call succeeds, the second prints the
CLI's sign-in error **(lab)**:

```text
05:11:07.705 [INFO] ChainedTokenCredential - Azure Identity => Attempted credential AzureCliCredential returns a token
getToken(https://management.azure.com/.default) -> token in 176 ms, aud=a1111111-0000-0000-0000-00000000000a oid=11111111-aaaa-0000-0000-000000000001 ...
05:11:07.717 [INFO] ChainedTokenCredential - Azure Identity => Cached credential AzureCliCredential is unavailable.
getToken(https://management.azure.com/.default) -> CredentialUnavailableException after 7 ms
AzureCliCredential authentication unavailable. Please run 'az login' to set up account. To further mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azsdk/java/identity/azclicredential/troubleshoot
```

This is rule 4: the remembered credential failed and nothing else was tried. The SDK recognises
"az login" or "az account set" in the CLI's output and reports "unavailable"; other CLI output
becomes the error message.

### 5.9 `AZURE_TOKEN_CREDENTIALS`, and the checks at `build()`

The chain each value builds (mode `chain-only`) **(lab)**:

| `AZURE_TOKEN_CREDENTIALS` | Chain |
|---|---|
| (unset) | Environment → WorkloadIdentity → ManagedIdentity → IntelliJ → VisualStudioCode → AzureCli → AzurePowerShell → AzureDeveloperCli → Broker |
| `prod` | EnvironmentCredential → WorkloadIdentityCredential → ManagedIdentityCredential |
| `dev` | IntelliJCredential → VisualStudioCodeCredential → AzureCliCredential → AzurePowerShellCredential → AzureDeveloperCliCredential → BrokerCredential |
| `ManagedIdentityCredential` | ManagedIdentityCredential (and no IMDS probe) |
| `azureclicredential` | AzureCliCredential (case doesn't matter) |
| `BrokerCredential` | `build()` fails |

```text
build() -> IllegalArgumentException: Invalid value for AZURE_TOKEN_CREDENTIALS: 'brokercredential'. Valid values are: 'prod', 'dev', or one of [EnvironmentCredential, WorkloadIdentityCredential, ManagedIdentityCredential, IntelliJCredential, AzureCliCredential, AzurePowerShellCredential, AzureDeveloperCliCredential, VisualStudioCodeCredential] (case-insensitive). To mitigate this issue, please refer to the troubleshooting guidelines here at https://aka.ms/azure-identity-java-default-azure-credential-troubleshoot
```

`requireEnvVars=AZURE_CLIENT_ID,AZURE_TENANT_ID,AZURE_CLIENT_SECRET` with only `AZURE_CLIENT_ID` set:

```text
build() -> IllegalStateException: Required environment variables are missing: AZURE_TENANT_ID, AZURE_CLIENT_SECRET. Ensure these environment variables are set before creating the DefaultAzureCredential. See https://aka.ms/azsdk/java/identity/defaultazurecredential/troubleshoot for more information.
```

Both a client id and a resource id for the managed identity:

```text
build() -> IllegalStateException: Only one of managedIdentityClientId and managedIdentityResourceId can be specified.
```

All three fail at startup, before any token is requested, which is the point: a misconfigured
deployment stops at once instead of on the first request.

## 6. Using it well

1. **Fine for development; pin it down in production.** Microsoft's guidance is to use
   `DefaultAzureCredential` to get started and on developer machines, and in production either a
   specific credential (`ManagedIdentityCredential`, `WorkloadIdentityCredential`) or
   `AZURE_TOKEN_CREDENTIALS` set to `prod` or to one credential **(docs)**. The lab showed why:
   an extra variable changes the identity (§5.5), a wrong secret hides a working managed identity
   (§5.3), and probing costs time (§5.4).
2. **Set `AZURE_TOKEN_CREDENTIALS` in the deployment, not the code.** The same jar can stay on
   `DefaultAzureCredential`, with the image's environment saying
   `AZURE_TOKEN_CREDENTIALS=ManagedIdentityCredential` (or `WorkloadIdentityCredential` on AKS).
3. **Name the user-assigned identity on the builder** with `managedIdentityClientId(...)` instead of
   relying on `AZURE_CLIENT_ID`, which `EnvironmentCredential` and workload identity read too.
4. **Build it once and share it.** The search happens on the first `getToken`, and the winner is
   remembered per instance. A new instance per request repeats the search and loses MSAL's cache.
5. **Read the joined message when it fails.** It lists every credential's reason in chain order.
   `AZURE_LOG_LEVEL=info` (or an SLF4J logger at INFO for `com.azure.identity`) logs which one
   answered; `enableAccountIdentifierLogging()` adds who the token is for.
6. **Remember rule 4 for long-running processes.** If the remembered credential starts failing,
   e.g. a developer's `az` sign-in expires, the instance won't try anything else.
7. **Use `requireEnvVars` for the variables a deployment must have**, so a missing secret fails at
   startup with a clear message.

## 7. Where floci-az differs from Entra

| Behaviour | floci-az (`nightly-11222026`) | Entra and Azure **(docs)** |
|---|---|---|
| Federated client assertion | accepted unsigned, with no federated credential | signature checked against the issuer's JWKS; `iss`/`sub`/`aud` must match a federated credential |
| Audience when several scopes are sent | the first scope (`openid` for the Key Vault call) | the resource of the `.default` scope |
| IMDS client id | any unknown id → 400 "Identity not found" | the same error when the identity isn't attached to the VM |
| IMDS `xms_mirid` | the subscription | the identity's or VM's full resource id |
| IMDS address | `https://127.0.0.1:4578` through `AZURE_POD_IDENTITY_AUTHORITY_HOST` | `http://169.254.169.254`, plain HTTP, reachable only from the VM |
| App Service secret | fixed `floci-az-msi-secret` | a random per-app value in `IDENTITY_HEADER` |

## Sources

- azure-identity 1.19.0 sources: `DefaultAzureCredentialBuilder`, `ChainedTokenCredential`,
  `EnvironmentCredential`, `WorkloadIdentityCredential`, `ManagedIdentityCredential`,
  `AzureCliCredential`, `implementation/IdentityClient`, `implementation/IdentityClientBase`,
  `implementation/util/IdentityUtil` (Maven Central `com.azure:azure-identity:1.19.0:sources`)
- msal4j 1.26.0 sources: `ManagedIdentityClient`, `IMDSManagedIdentitySource`
- Microsoft Learn, Credential chains in the Azure Identity library for Java: https://learn.microsoft.com/azure/developer/java/sdk/authentication/credential-chains
- Microsoft Learn, Troubleshoot DefaultAzureCredential (Java): https://aka.ms/azure-identity-java-default-azure-credential-troubleshoot
- Microsoft Learn, DefaultAzureCredentialOptions (.NET): https://learn.microsoft.com/dotnet/api/azure.identity.defaultazurecredentialoptions
- Microsoft Learn, How to use managed identities on a VM to acquire an access token: https://learn.microsoft.com/entra/identity/managed-identities-azure-resources/how-to-use-vm-token
- floci-az: https://github.com/floci-io/floci-az
