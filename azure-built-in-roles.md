# Azure built-in roles

Every built-in Azure RBAC role, with its id and Azure's own description, and a shorter list of the roles you will
actually use, with when to use each one. The list (923 roles) was read from a local floci-az container (lab);
the "Use it when" text is mine, from the Microsoft docs (docs).

- floci-az (`floci/floci-az:nightly`, revision `0f6d082`) ships a copy of Azure's built-in role definitions, with the
  same names, ids, descriptions and permissions. It is a snapshot: Azure adds and renames roles every month, so for
  the current list run `az role definition list --query "[?roleType=='BuiltInRole']"` against real Azure, or see
  the Microsoft Learn page in [Sources](#sources).
- Role ids are the same in every tenant, so scripts and Bicep can use the id instead of the name.
- Background: [azure.md](azure.md) §4 (identities) and [azure-identity-flows.md](azure-identity-flows.md) §12
  (a role assignment in the lab).

## Contents

- [1. Reading the list from the container (lab)](#1-reading-the-list-from-the-container-lab)
- [2. What a role is made of](#2-what-a-role-is-made-of)
- [3. The roles you will actually use, and when](#3-the-roles-you-will-actually-use-and-when)
- [4. Picking a role](#4-picking-a-role)
- [5. All 923 built-in roles, by resource provider](#5-all-923-built-in-roles-by-resource-provider)
- [Sources](#sources)

## 1. Reading the list from the container (lab)

The container ran with RBAC enforcement off (the default), so no token was needed. In real Azure send
`Authorization: Bearer $ARM_TOKEN`; any principal that can read the subscription can list role definitions.

```sh
docker run -d --rm --name floci-roles -p 127.0.0.1:4599:4577 floci/floci-az:nightly

curl -s 'http://127.0.0.1:4599/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions?api-version=2022-04-01' \
  -o roles.json
jq '.value | length' roles.json                                     # 923
jq '[.value[].properties.type] | unique' roles.json                 # ["BuiltInRole"]
```

One role by id. Request:

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/b24988ac-6180-42a0-ab88-20f7382dd24c?api-version=2022-04-01 HTTP/1.1
Host: 127.0.0.1:4599
```

Response:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "id": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/b24988ac-6180-42a0-ab88-20f7382dd24c",
  "type": "Microsoft.Authorization/roleDefinitions",
  "name": "b24988ac-6180-42a0-ab88-20f7382dd24c",
  "properties": {
    "roleName": "Contributor",
    "type": "BuiltInRole",
    "description": "Grants full access to manage all resources, but does not allow you to assign roles in Azure RBAC, manage assignments in Azure Blueprints, or share image galleries.",
    "assignableScopes": [
      "/"
    ],
    "permissions": [
      {
        "actions": [
          "*"
        ],
        "notActions": [
          "Microsoft.Authorization/*/Delete",
          "Microsoft.Authorization/*/Write",
          "Microsoft.Authorization/elevateAccess/Action",
          "Microsoft.Blueprint/blueprintAssignments/write",
          "Microsoft.Blueprint/blueprintAssignments/delete",
          "Microsoft.Compute/galleries/share/action",
          "Microsoft.Purview/consents/write",
          "Microsoft.Purview/consents/delete",
          "Microsoft.Resources/deploymentStacks/manageDenySetting/action",
          "Microsoft.Subscription/cancel/action",
          "Microsoft.Subscription/enable/action"
        ],
        "dataActions": [],
        "notDataActions": []
      }
    ],
    "createdOn": null,
    "updatedOn": null,
    "createdBy": null,
    "updatedBy": null
  }
}
```

A role by name, with `$filter` (Azure also accepts `type eq 'BuiltInRole'` and `type eq 'CustomRole'`):

```http
GET /subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions?api-version=2022-04-01&$filter=roleName%20eq%20'AcrPull' HTTP/1.1
Host: 127.0.0.1:4599
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "value": [
    {
      "id": "/subscriptions/00000000-0000-0000-0000-000000000001/providers/Microsoft.Authorization/roleDefinitions/7f951dda-4ed3-4680-a7ca-43fe172d538d",
      "type": "Microsoft.Authorization/roleDefinitions",
      "name": "7f951dda-4ed3-4680-a7ca-43fe172d538d",
      "properties": {
        "roleName": "AcrPull",
        "type": "BuiltInRole",
        "description": "acr pull",
        "assignableScopes": [
          "/"
        ],
        "permissions": [
          {
            "actions": [
              "Microsoft.ContainerRegistry/registries/pull/read"
            ],
            "notActions": [],
            "dataActions": [],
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

floci-az's copy has the description `acr pull` for AcrPull; Azure's text is "acr pull" too.

## 2. What a role is made of

- **actions / notActions**: control-plane operations on Azure Resource Manager (`management.azure.com`), such as
  `Microsoft.Storage/storageAccounts/write`. `*` is every operation; `*/read` is every read.
- **dataActions / notDataActions**: data-plane operations on the service itself, such as
  `Microsoft.Storage/storageAccounts/blobServices/containers/blobs/read` (the blob's contents). Owner and Contributor
  have no dataActions, so they cannot read blobs or secrets through Entra tokens; that needs a data role.
- **notActions is not a deny.** It only removes operations from this role's `*`. Another role assignment can still
  grant them. Real denies are deny assignments.
- **assignableScopes** `["/"]` means it can be assigned at any scope. The scope is chosen in the role assignment.

The four general roles side by side, from the container:

| Role | actions | notActions (shortened) | Can assign roles |
|---|---|---|---|
| Owner | `*` | none | yes |
| Contributor | `*` | `Microsoft.Authorization/*/Delete`, `Microsoft.Authorization/*/Write`, `Microsoft.Authorization/elevateAccess/Action` and 8 more | no |
| Reader | `*/read` | none | no |
| User Access Administrator | `*/read`, `Microsoft.Authorization/*`, `Microsoft.Support/*` | none | yes |
| Role Based Access Control Administrator | `Microsoft.Authorization/roleAssignments/write`, `Microsoft.Authorization/roleAssignments/delete`, `*/read`, `Microsoft.Support/*` | none | yes |

Contributor's `Microsoft.Authorization/*/Write` and `*/Delete` in notActions are what stop it from creating role
assignments. User Access Administrator and Role Based Access Control Administrator are the opposite: they can grant
access but cannot change resources.

## 3. The roles you will actually use, and when

The description column is Azure's text, as the container returned it.

### General

| Role | Azure description | Use it when |
|---|---|---|
| Reader (`acdd72a7-3385-48ef-bd42-f606fba81ae7`) | View all resources, but does not allow you to make any changes. | Someone or something only needs to look: auditors, dashboards, a pipeline that runs What-If. Reads the control plane only, so it cannot read blob contents or secrets. |
| Contributor (`b24988ac-6180-42a0-ab88-20f7382dd24c`) | Grants full access to manage all resources, but does not allow you to assign roles in Azure RBAC, manage assignments in Azure Blueprints, or share image galleries. | A deployment pipeline or a team that creates and changes resources in its own resource group. It cannot grant access, so it cannot hand itself more. |
| Owner (`8e3af657-a8ff-443c-a75c-2fe8c4bcb635`) | Grants full access to manage all resources, including the ability to assign roles in Azure RBAC. | Rarely. Only for the few people who run a subscription. Everything Contributor can do plus role assignments, so it is the role an attacker wants. |

### Access management

| Role | Azure description | Use it when |
|---|---|---|
| User Access Administrator (`18d7d88d-d35e-4fb5-a5c3-7773c20a72d9`) | Lets you manage user access to Azure resources. | Someone who manages access but should not change resources. It can assign any role, including Owner, so treat it like Owner. |
| Role Based Access Control Administrator (`f58310d9-a9f6-439a-9e8d-f62e7b41a168`) | Manage access to Azure resources by assigning roles using Azure RBAC. This role does not allow you to manage access using other ways, such as Azure Policy. | Delegating access management with limits: assign it with a condition that restricts which roles and which principal types it may assign. The usual replacement for Owner on a pipeline that must create role assignments. |

### Storage

| Role | Azure description | Use it when |
|---|---|---|
| Storage Blob Data Reader (`2a2b9908-6ea1-4ae2-8e65-a410df84e7d1`) | Allows for read access to Azure Storage blob containers and data | An app's identity reads blobs (config, models, reports). The usual role for a managed identity that downloads. |
| Storage Blob Data Contributor (`ba92f5b4-2d11-453d-a403-e96b0029c9fe`) | Allows for read, write and delete access to Azure Storage blob containers and data | An app's identity uploads, overwrites and deletes blobs. The role used in the lab's lifecycle run (azure-identity-flows.md §12). |
| Storage Blob Data Owner (`b7e6dc6d-f1e8-4753-8033-0f276bb0955b`) | Allows for full access to Azure Storage blob containers and data, including assigning POSIX access control. | The identity must also set POSIX ACLs on a Data Lake Gen2 account. Otherwise use Contributor. |
| Storage Queue Data Message Sender (`c6a89b2d-59bc-44d0-9896-0f6e12d7b80a`) | Allows for sending of Azure Storage queue messages | A producer that only puts messages on a queue. |
| Storage Queue Data Contributor (`974c5e8b-45b9-4653-ba55-5f855dd0fb88`) | Allows for read, write, and delete access to Azure Storage queues and queue messages | A worker that reads, processes and deletes queue messages. |
| Storage Account Contributor (`17d1049b-9a84-46fb-8f53-869881c3d3ab`) | Lets you manage storage accounts, including accessing storage account keys which provide full access to storage account data. | Managing the account itself (networking, SKU, keys). It can list the account keys, and a key opens all the data, so do not give it to an app. |

### Key Vault (vaults using the Azure RBAC permission model)

| Role | Azure description | Use it when |
|---|---|---|
| Key Vault Secrets User (`4633458b-17de-408a-b874-0445c86b69e6`) | Read secret contents. Only works for key vaults that use the 'Azure role-based access control' permission model. | An app reads secrets at runtime, for example through the Secrets Store CSI driver. Read-only on secret values. |
| Key Vault Secrets Officer (`b86a8fe4-44ce-4948-aee5-eccb2c155cd7`) | Perform any action on the secrets of a key vault, except manage permissions. Only works for key vaults that use the 'Azure role-based access control' permission model. | A pipeline or person that writes and rotates secrets. |
| Key Vault Crypto User (`12338af0-0e69-4776-bea7-57ae8d297424`) | Perform cryptographic operations using keys. Only works for key vaults that use the 'Azure role-based access control' permission model. | An app signs, verifies, wraps or unwraps with a key that never leaves the vault. |
| Key Vault Crypto Service Encryption User (`e147488a-f6f5-4113-8e2d-b22465e65bf6`) | Read metadata of keys and perform wrap/unwrap operations. Only works for key vaults that use the 'Azure role-based access control' permission model. | An Azure service (Storage, SQL, Disk Encryption Set) uses a customer-managed key: it gets wrap and unwrap only. |
| Key Vault Certificates Officer (`a4417e6f-fecd-4de8-b567-7b0420556985`) | Perform any action on the certificates of a key vault, except manage permissions. Only works for key vaults that use the 'Azure role-based access control' permission model. | Managing certificates and their renewal. |
| Key Vault Reader (`21090545-7ca7-4776-b22c-e363652d74d2`) | Read metadata of key vaults and its certificates, keys, and secrets. Cannot read sensitive values such as secret contents or key material. Only works for key vaults that use the 'Azure role-based access control' permission model. | Seeing that vaults, secrets and keys exist (their metadata) without reading any value. |
| Key Vault Administrator (`00482a5a-887f-4fb3-b363-3b7fe8e74483`) | Perform all data plane operations on a key vault and all objects in it, including certificates, keys, and secrets. Cannot manage key vault resources or manage role assignments. Only works for key vaults that use the 'Azure role-based access control' permission model. | The vault's admins: every data action on keys, secrets and certificates. Not for apps. |
| Key Vault Data Access Administrator (`8b54135c-b56d-4d72-a534-26097cfdc8d8`) | Manage access to Azure Key Vault by adding or removing role assignments for the Key Vault Administrator, Key Vault Certificates Officer, Key Vault Crypto Officer, Key Vault Crypto Service Encryption User, Key Vault Crypto User, Key Vault Reader, Key Vault Secrets Officer, or Key Vault Secrets User roles. Includes an ABAC condition to constrain role assignments. | Delegating who may use a vault: it can assign only the Key Vault data roles. |

### Container registry

| Role | Azure description | Use it when |
|---|---|---|
| AcrPull (`7f951dda-4ed3-4680-a7ca-43fe172d538d`) | acr pull | Anything that pulls images: the AKS kubelet identity, App Service, Container Apps. `az aks update --attach-acr` assigns this. |
| AcrPush (`8311e382-0749-4cb8-b61a-304f252e45ec`) | acr push | A CI pipeline that pushes images (it can also pull). |

### AKS

| Role | Azure description | Use it when |
|---|---|---|
| Azure Kubernetes Service Cluster User Role (`4abbcc35-e782-43d8-92c5-2d3f1bd2253f`) | List cluster user credential action. | Running `az aks get-credentials` to get a kubeconfig for Entra sign-in. Gives no rights inside the cluster on its own: Kubernetes RBAC or the AKS RBAC roles below decide that. |
| Azure Kubernetes Service Cluster Admin Role (`0ab0b1a8-8aac-4efd-b8c2-3ee1fb270be8`) | List cluster admin credential action. | Getting the local admin kubeconfig (`--admin`). Avoid; disable local accounts where you can. |
| Azure Kubernetes Service RBAC Reader (`7f6c6a51-bcf8-42ba-9220-52d62157d7db`) | Allows read-only access to see most objects in a namespace. It does not allow viewing roles or role bindings. This role does not allow viewing Secrets, since reading the contents of Secrets enables access to ServiceAccount credentials in the namespace, which would allow API access as any ServiceAccount in the namespace (a form of privilege escalation). Applying this role at cluster scope will give access across all namespaces. | Read most objects in a namespace (not Secrets), when the cluster uses Azure RBAC for Kubernetes authorization. |
| Azure Kubernetes Service RBAC Writer (`a7ffa36f-339b-4b5c-8bdf-e2c188b2c0eb`) | Allows read/write access to most objects in a namespace.This role does not allow viewing or modifying roles or role bindings. However, this role allows accessing Secrets and running Pods as any ServiceAccount in the namespace, so it can be used to gain the API access levels of any ServiceAccount in the namespace. Applying this role at cluster scope will give access across all namespaces. | Deploy and change workloads in a namespace, including reading Secrets. |
| Azure Kubernetes Service RBAC Admin (`3498e952-d568-435e-9b2c-8d77e338d7f7`) | Lets you manage all resources under cluster/namespace, except update or delete resource quotas and namespaces. | Full control within a namespace, including Roles and RoleBindings. |
| Azure Kubernetes Service RBAC Cluster Admin (`b1ff04bb-8a4e-4dc4-8eb5-8693973ce19b`) | Lets you manage all resources in the cluster. | Full control of the whole cluster. Platform team only. |
| Azure Kubernetes Service Contributor Role (`ed7f3fbd-7b88-4dd4-9017-9adb7ce333f8`) | Grants access to read and write Azure Kubernetes Service clusters | Creating and changing the AKS resource (node pools, upgrades) without broader Contributor rights. |

### Managed identities

| Role | Azure description | Use it when |
|---|---|---|
| Managed Identity Operator (`f1a07417-d97a-45cb-824c-7a7467783830`) | Read and Assign User Assigned Identity | Attaching an existing user-assigned identity to a VM, App Service or AKS. This is the `assign/action` the attach step needs. |
| Managed Identity Contributor (`e40ec5ca-96e0-45a2-b4ff-59039f2c2b59`) | Create, Read, Update, and Delete User Assigned Identity | Creating, updating and deleting user-assigned identities. |
| Managed Identity Federated Identity Credential Contributor (`7e559ce2-48d7-4b27-9128-fa1b247f1308`) | Create, Read, Update, and Delete User Assigned Identity Federated Identity Credentials(FIC) | Adding federated credentials (AKS workload identity, GitHub Actions OIDC) to an identity without other rights over it. |

### Compute and networking

| Role | Azure description | Use it when |
|---|---|---|
| Virtual Machine Contributor (`9980e02c-c2be-4d73-94e8-173b1dc7cf3c`) | Lets you manage virtual machines, but not access to them, and not the virtual network or storage account they're connected to. | Managing VMs without access to the VNet or storage account they use. |
| Virtual Machine User Login (`fb879df8-f326-4884-b1cf-06f3ad86be52`) | View Virtual Machines in the portal and login as a regular user. | Entra sign-in to a VM (SSH or RDP) as a normal user. |
| Virtual Machine Administrator Login (`1c0163c0-47e6-4577-8991-ea5c82e286e4`) | View Virtual Machines in the portal and login as administrator | Entra sign-in to a VM as root or local administrator. |
| Network Contributor (`4d97b98b-1d4f-4787-a291-c67834d212e7`) | Lets you manage networks, but not access to them. | Managing VNets, subnets, NSGs and load balancers. AKS clusters with a custom VNet often need it on the subnet for the cluster identity. |

### Monitoring and operations

| Role | Azure description | Use it when |
|---|---|---|
| Monitoring Reader (`43d0d8ad-25c7-4714-9337-8ba259a9fe05`) | Can read all monitoring data. | Reading metrics, logs and alert settings: on-call, Grafana data source. |
| Monitoring Contributor (`749f88d5-cbae-40b8-bcfc-e573ddc772fa`) | Can read all monitoring data and update monitoring settings. | Creating alerts, diagnostic settings and dashboards. |
| Monitoring Metrics Publisher (`3913510d-42f4-4e42-8a64-420c390055eb`) | Enables publishing metrics against Azure resources | An agent or app that pushes custom metrics or logs (Azure Monitor ingestion). |
| Log Analytics Reader (`73c42c96-874c-492b-b04d-ab87d138a893`) | Log Analytics Reader can view and search all monitoring data as well as and view monitoring settings, including viewing the configuration of Azure diagnostics on all Azure resources. | Querying a Log Analytics workspace. |
| Tag Contributor (`4a9ae827-6dc8-4573-8ac7-8239d42aa03f`) | Lets you manage tags on entities, without providing access to the entities themselves. | Managing tags without changing the resources themselves. |
| Resource Policy Contributor (`36243c78-bf99-498c-9df9-86d9f8d28608`) | Users with rights to create/modify resource policy, create support ticket and read resources/hierarchy. | Creating and assigning Azure Policy. |
| Billing Reader (`fa23ad8b-c56e-40d8-ac0c-ce449e1d2c64`) | Allows read access to billing data | Finance views cost and invoices. |
| Security Reader (`39bc4728-0917-49c7-9d2c-d95423bc2eb4`) | Security Reader Role | Reading Defender for Cloud recommendations and alerts. |
| Support Request Contributor (`cfd33db0-3dd1-45e3-aa9d-cdbdf3b6f24e`) | Lets you create and manage Support requests | Opening Azure support tickets. |

### Messaging and data

| Role | Azure description | Use it when |
|---|---|---|
| Azure Service Bus Data Sender (`69a216fc-b8fb-44d8-bc22-1f3c2cd27a39`) | Allows for send access to Azure Service Bus resources. | A producer that sends to a Service Bus queue or topic. |
| Azure Service Bus Data Receiver (`4f6d3b9b-027b-4f4c-9142-0e5a2a2247e0`) | Allows for receive access to Azure Service Bus resources. | A consumer that receives from a queue or subscription. |
| Azure Event Hubs Data Sender (`2b629674-e913-4c01-ae53-ef4638d8f975`) | Allows send access to Azure Event Hubs resources. | A producer that sends events to an event hub. |
| Azure Event Hubs Data Receiver (`a638d3c7-ab3a-418d-83e6-5f17a39d4fde`) | Allows receive access to Azure Event Hubs resources. | A consumer that reads events from an event hub. |
| App Configuration Data Reader (`516239f1-63e1-4d78-a4de-a74fb236a071`) | Allows read access to App Configuration data. | An app reads its key-values from App Configuration with its identity. |
| Cognitive Services OpenAI User (`5e0bd9bd-7b93-4f28-af87-19fc36ad61bd`) | Ability to view files, models, deployments. Readers can't make any changes They can inference and create images | An app calls Azure OpenAI deployments with Entra tokens instead of an API key. |

## 4. Picking a role

1. **Start from what the code calls.** An app that reads blobs needs Storage Blob Data Reader, not Contributor:
   Contributor cannot read blob contents with a token at all, and it can change or delete the account.
2. **Prefer the smallest scope.** Assign on the storage account, vault or container, not the subscription. The
   scope lives on the role assignment, not on the role.
3. **Watch the roles that can assign roles.** Owner, User Access Administrator and Role Based Access Control
   Administrator let a principal give itself anything. In section 5 these are marked "assigns roles".
   The container's list has 28 such roles, many of them service "Owner" or "Administrator" roles.
4. **Some management roles reach the data anyway.** Storage Account Contributor can list account keys, and a key
   opens every blob. Contributor on a Key Vault that uses access policies can add itself an access policy.
5. **No built-in role fits?** Write a custom role with just the actions needed. Custom roles have `type:
   CustomRole` and their own id per tenant.

## 5. All 923 built-in roles, by resource provider

Grouped by the resource provider most of the role's operations belong to. "General" holds the roles that only use
`*`, `*/read`, Microsoft.Authorization, Microsoft.Resources, Microsoft.Insights or Microsoft.Support.

Kind: **read** = control-plane reads only; **manage** = control-plane changes; **data** = data-plane operations
(and at most control-plane reads); **assigns roles** = can create role assignments.

Providers: [General](#general-40) (40), [Anyscale.Platform](#anyscaleplatform-3) (3), [ArizeAi.ObservabilityEval](#arizeaiobservabilityeval-1) (1), [Astronomer.Astro](#astronomerastro-1) (1), [Commvault.ContentStore](#commvaultcontentstore-1) (1), [Dell.Storage](#dellstorage-1) (1), [Dynatrace.Observability](#dynatraceobservability-1) (1), [Informatica.DataManagement](#informaticadatamanagement-1) (1), [LambdaTest.HyperExecute](#lambdatesthyperexecute-1) (1), [Microsoft.AAD](#microsoftaad-1) (1), [Microsoft.AgFoodPlatform](#microsoftagfoodplatform-12) (12), [Microsoft.AlertsManagement](#microsoftalertsmanagement-4) (4), [Microsoft.AnyBuild](#microsoftanybuild-1) (1), [Microsoft.ApiCenter](#microsoftapicenter-5) (5), [Microsoft.ApiManagement](#microsoftapimanagement-11) (11), [Microsoft.App](#microsoftapp-20) (20), [Microsoft.AppConfiguration](#microsoftappconfiguration-4) (4), [Microsoft.AppLink](#microsoftapplink-1) (1), [Microsoft.AppPlatform](#microsoftappplatform-15) (15), [Microsoft.Approvals](#microsoftapprovals-3) (3), [Microsoft.ArcContainerStorage](#microsoftarccontainerstorage-1) (1), [Microsoft.Attestation](#microsoftattestation-2) (2), [Microsoft.Automanage](#microsoftautomanage-1) (1), [Microsoft.Automation](#microsoftautomation-4) (4), [Microsoft.AutonomousDevelopmentPlatform](#microsoftautonomousdevelopmentplatform-3) (3), [Microsoft.AwsConnector](#microsoftawsconnector-1) (1), [Microsoft.AzureActiveDirectory](#microsoftazureactivedirectory-2) (2), [Microsoft.AzureArcData](#microsoftazurearcdata-3) (3), [Microsoft.AzureBusinessContinuity](#microsoftazurebusinesscontinuity-2) (2), [Microsoft.AzureContextCache](#microsoftazurecontextcache-2) (2), [Microsoft.AzureDataTransfer](#microsoftazuredatatransfer-1) (1), [Microsoft.AzureFleet](#microsoftazurefleet-1) (1), [Microsoft.AzureResilienceManagement](#microsoftazureresiliencemanagement-14) (14), [Microsoft.AzureSphere](#microsoftazuresphere-4) (4), [Microsoft.AzureStack](#microsoftazurestack-3) (3), [Microsoft.AzureStackHCI](#microsoftazurestackhci-8) (8), [Microsoft.Batch](#microsoftbatch-4) (4), [Microsoft.BigAnalytics](#microsoftbiganalytics-1) (1), [Microsoft.Billing](#microsoftbilling-3) (3), [Microsoft.Bing](#microsoftbing-1) (1), [Microsoft.BizTalkServices](#microsoftbiztalkservices-1) (1), [Microsoft.Blockchain](#microsoftblockchain-1) (1), [Microsoft.Blueprint](#microsoftblueprint-2) (2), [Microsoft.BotService](#microsoftbotservice-1) (1), [Microsoft.Cache](#microsoftcache-4) (4), [Microsoft.Capacity](#microsoftcapacity-1) (1), [Microsoft.Carbon](#microsoftcarbon-1) (1), [Microsoft.Cdn](#microsoftcdn-9) (9), [Microsoft.ChangeSafety](#microsoftchangesafety-1) (1), [Microsoft.Chaos](#microsoftchaos-8) (8), [Microsoft.ClassicCompute](#microsoftclassiccompute-1) (1), [Microsoft.ClassicNetwork](#microsoftclassicnetwork-4) (4), [Microsoft.ClassicStorage](#microsoftclassicstorage-2) (2), [Microsoft.CloudTest](#microsoftcloudtest-2) (2), [Microsoft.CodeSigning](#microsoftcodesigning-2) (2), [Microsoft.CognitiveSearch](#microsoftcognitivesearch-2) (2), [Microsoft.CognitiveServices](#microsoftcognitiveservices-38) (38), [Microsoft.Communication](#microsoftcommunication-1) (1), [Microsoft.Compute](#microsoftcompute-28) (28), [Microsoft.ComputeLimit](#microsoftcomputelimit-1) (1), [Microsoft.ComputeSchedule](#microsoftcomputeschedule-4) (4), [Microsoft.ConfidentialLedger](#microsoftconfidentialledger-3) (3), [Microsoft.Confluent](#microsoftconfluent-1) (1), [Microsoft.ConnectedVMwarevSphere](#microsoftconnectedvmwarevsphere-1) (1), [Microsoft.Consumption](#microsoftconsumption-1) (1), [Microsoft.ContainerInstance](#microsoftcontainerinstance-1) (1), [Microsoft.ContainerRegistry](#microsoftcontainerregistry-23) (23), [Microsoft.ContainerService](#microsoftcontainerservice-36) (36), [Microsoft.CustomerLockbox](#microsoftcustomerlockbox-1) (1), [Microsoft.D365CustomerInsights](#microsoftd365customerinsights-1) (1), [Microsoft.Dashboard](#microsoftdashboard-6) (6), [Microsoft.Databox](#microsoftdatabox-2) (2), [Microsoft.DataBoxEdge](#microsoftdataboxedge-1) (1), [Microsoft.Databricks](#microsoftdatabricks-1) (1), [Microsoft.Datadog](#microsoftdatadog-1) (1), [Microsoft.DataFactory](#microsoftdatafactory-1) (1), [Microsoft.DataMigration](#microsoftdatamigration-3) (3), [Microsoft.DataProtection](#microsoftdataprotection-3) (3), [Microsoft.DBforMySQL](#microsoftdbformysql-2) (2), [Microsoft.DBforPostgreSQL](#microsoftdbforpostgresql-1) (1), [Microsoft.DesktopVirtualization](#microsoftdesktopvirtualization-13) (13), [Microsoft.DevCenter](#microsoftdevcenter-5) (5), [Microsoft.DeviceOnboarding](#microsoftdeviceonboarding-2) (2), [Microsoft.DeviceRegistry](#microsoftdeviceregistry-6) (6), [Microsoft.Devices](#microsoftdevices-6) (6), [Microsoft.DeviceUpdate](#microsoftdeviceupdate-8) (8), [Microsoft.DevOpsInfrastructure](#microsoftdevopsinfrastructure-1) (1), [Microsoft.DevTestLab](#microsoftdevtestlab-1) (1), [Microsoft.DigitalTwins](#microsoftdigitaltwins-2) (2), [Microsoft.Discovery](#microsoftdiscovery-8) (8), [Microsoft.DocumentDB](#microsoftdocumentdb-15) (15), [Microsoft.DurableTask](#microsoftdurabletask-3) (3), [Microsoft.Edge](#microsoftedge-8) (8), [Microsoft.EdgeManagement](#microsoftedgemanagement-1) (1), [Microsoft.EdgeMarketplace](#microsoftedgemarketplace-1) (1), [Microsoft.EdgeOrder](#microsoftedgeorder-2) (2), [Microsoft.EdgeOrderPartner](#microsoftedgeorderpartner-1) (1), [Microsoft.Elastic](#microsoftelastic-2) (2), [Microsoft.ElasticSan](#microsoftelasticsan-6) (6), [Microsoft.EnterpriseKnowledgeGraph](#microsoftenterpriseknowledgegraph-2) (2), [Microsoft.EnterpriseSupport](#microsoftenterprisesupport-1) (1), [Microsoft.EventGrid](#microsofteventgrid-10) (10), [Microsoft.EventHub](#microsofteventhub-5) (5), [Microsoft.Experimentation](#microsoftexperimentation-5) (5), [Microsoft.GcpConnector](#microsoftgcpconnector-1) (1), [Microsoft.Genome](#microsoftgenome-3) (3), [Microsoft.GuestConfiguration](#microsoftguestconfiguration-1) (1), [MICROSOFT.HDINSIGHT](#microsofthdinsight-5) (5), [Microsoft.HealthBot](#microsofthealthbot-8) (8), [Microsoft.HealthcareApis](#microsofthealthcareapis-12) (12), [Microsoft.HealthcareInterop](#microsofthealthcareinterop-1) (1), [Microsoft.HealthDataAIServices](#microsofthealthdataaiservices-4) (4), [Microsoft.HybridCompute](#microsofthybridcompute-17) (17), [Microsoft.HybridConnectivity](#microsofthybridconnectivity-2) (2), [Microsoft.HybridContainerService](#microsofthybridcontainerservice-6) (6), [Microsoft.HybridNetwork](#microsofthybridnetwork-1) (1), [Microsoft.Impact](#microsoftimpact-5) (5), [Microsoft.IndustryDataLifecycle](#microsoftindustrydatalifecycle-2) (2), [Microsoft.InferenceService](#microsoftinferenceservice-3) (3), [Microsoft.IntelligentSystems](#microsoftintelligentsystems-1) (1), [Microsoft.IoTFirmwareDefense](#microsoftiotfirmwaredefense-3) (3), [Microsoft.KeyVault](#microsoftkeyvault-14) (14), [Microsoft.Kubernetes](#microsoftkubernetes-6) (6), [Microsoft.KubernetesConfiguration](#microsoftkubernetesconfiguration-8) (8), [Microsoft.KubernetesRuntime](#microsoftkubernetesruntime-2) (2), [Microsoft.LabServices](#microsoftlabservices-6) (6), [Microsoft.LoadTestService](#microsoftloadtestservice-6) (6), [Microsoft.Logic](#microsoftlogic-5) (5), [Microsoft.MachineLearningServices](#microsoftmachinelearningservices-10) (10), [Microsoft.Maintenance](#microsoftmaintenance-1) (1), [Microsoft.ManagedIdentity](#microsoftmanagedidentity-4) (4), [Microsoft.ManagedNetworkFabric](#microsoftmanagednetworkfabric-3) (3), [Microsoft.ManagedServices](#microsoftmanagedservices-1) (1), [Microsoft.Maps](#microsoftmaps-5) (5), [Microsoft.MessagingCatalog](#microsoftmessagingcatalog-1) (1), [Microsoft.MessagingConnectors](#microsoftmessagingconnectors-1) (1), [Microsoft.Mission](#microsoftmission-8) (8), [Microsoft.MixedReality](#microsoftmixedreality-10) (10), [Microsoft.Monitor](#microsoftmonitor-3) (3), [Microsoft.NetApp](#microsoftnetapp-2) (2), [Microsoft.Network](#microsoftnetwork-42) (42), [Microsoft.NetworkCloud](#microsoftnetworkcloud-2) (2), [Microsoft.NexusIdentity](#microsoftnexusidentity-1) (1), [Microsoft.Notebooks](#microsoftnotebooks-1) (1), [Microsoft.OffAzureSpringBoot](#microsoftoffazurespringboot-1) (1), [Microsoft.OnlineExperimentation](#microsoftonlineexperimentation-4) (4), [Microsoft.OperationalInsights](#microsoftoperationalinsights-14) (14), [Microsoft.Orbital](#microsoftorbital-2) (2), [Microsoft.PlayFab](#microsoftplayfab-2) (2), [Microsoft.PolicyInsights](#microsoftpolicyinsights-3) (3), [Microsoft.Portal](#microsoftportal-1) (1), [Microsoft.PowerBI](#microsoftpowerbi-1) (1), [Microsoft.PowerPlatform](#microsoftpowerplatform-2) (2), [Microsoft.ProgrammableConnectivity](#microsoftprogrammableconnectivity-1) (1), [Microsoft.ProjectBabylon](#microsoftprojectbabylon-3) (3), [Microsoft.ProviderHub](#microsoftproviderhub-2) (2), [Microsoft.Purview](#microsoftpurview-3) (3), [Microsoft.Quantum](#microsoftquantum-2) (2), [Microsoft.Quota](#microsoftquota-3) (3), [Microsoft.RecoveryServices](#microsoftrecoveryservices-6) (6), [Microsoft.Relationships](#microsoftrelationships-3) (3), [Microsoft.Relay](#microsoftrelay-3) (3), [Microsoft.ResourceConnector](#microsoftresourceconnector-2) (2), [Microsoft.ResourceNotifications](#microsoftresourcenotifications-1) (1), [Microsoft.SaaSHub](#microsoftsaashub-1) (1), [Microsoft.Scheduler](#microsoftscheduler-1) (1), [microsoft.scvmm](#microsoftscvmm-2) (2), [Microsoft.Search](#microsoftsearch-4) (4), [Microsoft.SecretSyncController](#microsoftsecretsynccontroller-1) (1), [Microsoft.Security](#microsoftsecurity-8) (8), [Microsoft.SecurityDetonation](#microsoftsecuritydetonation-4) (4), [Microsoft.SecurityInsights](#microsoftsecurityinsights-4) (4), [Microsoft.ServiceBus](#microsoftservicebus-3) (3), [Microsoft.ServiceFabric](#microsoftservicefabric-2) (2), [Microsoft.ServiceLinker](#microsoftservicelinker-1) (1), [Microsoft.ServiceNetworking](#microsoftservicenetworking-1) (1), [Microsoft.ServicesHub](#microsoftserviceshub-2) (2), [Microsoft.SignalRService](#microsoftsignalrservice-8) (8), [Microsoft.SoftwarePlan](#microsoftsoftwareplan-2) (2), [Microsoft.Solutions](#microsoftsolutions-3) (3), [Microsoft.Sovereign](#microsoftsovereign-5) (5), [Microsoft.Sql](#microsoftsql-4) (4), [Microsoft.StandbyPool](#microsoftstandbypool-1) (1), [Microsoft.Storage](#microsoftstorage-38) (38), [Microsoft.StorageActions](#microsoftstorageactions-1) (1), [Microsoft.StorageSync](#microsoftstoragesync-2) (2), [Microsoft.StreamAnalytics](#microsoftstreamanalytics-3) (3), [Microsoft.SupercomputerInfrastructure](#microsoftsupercomputerinfrastructure-1) (1), [Microsoft.TestBase](#microsofttestbase-1) (1), [Microsoft.ToolchainOrchestrator](#microsofttoolchainorchestrator-2) (2), [Microsoft.UsageBilling](#microsoftusagebilling-2) (2), [Microsoft.VideoIndexer](#microsoftvideoindexer-2) (2), [Microsoft.Web](#microsoftweb-12) (12), [Microsoft.WeightsAndBiases](#microsoftweightsandbiases-1) (1), [Microsoft.Windows365](#microsoftwindows365-1) (1), [Microsoft.WorkloadBuilder](#microsoftworkloadbuilder-1) (1), [MongoDB.Atlas](#mongodbatlas-1) (1), [NewRelic.APM](#newrelicapm-1) (1), [NewRelic.Observability](#newrelicobservability-1) (1), [NGINX.NGINXPLUS](#nginxnginxplus-1) (1), [Oracle.Database](#oracledatabase-8) (8), [PaloAltoNetworks.Cloudngfw](#paloaltonetworkscloudngfw-1) (1), [Pinecone.VectorDb](#pineconevectordb-1) (1), [PureStorage.Block](#purestorageblock-3) (3), [successbricks.cleardb](#successbrickscleardb-1) (1)

### General (40)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Access Review Operator Service Role | `76cc9ee4-d5d3-4a45-a930-26add3d73475` | manage | Lets you grant Access Review System app permissions to discover and revoke access as needed by the access review process. |
| Advisor Recommendations Contributor | `f680209a-a2a2-4e0d-aa81-5d2a65c13604` | manage | View assessment recommendations, accepted review recommendations, and manage the recommendations lifecycle (mark recommendations as completed, postponed or dismissed, in progress, or not started). |
| Advisor Recommendations Contributor (Assessments and Reviews) | `6b534d80-e337-47c4-864f-140f5c7f593d` | manage | View assessment recommendations, accepted review recommendations, and manage the recommendations lifecycle (mark recommendations as completed, postponed or dismissed, in progress, or not started). |
| Advisor Reviews Contributor | `8aac15f0-d885-4138-8afa-bfb5872f7d13` | manage | View reviews for a workload and triage recommendations linked to them. |
| Advisor Reviews Reader | `c64499e0-74c3-47ad-921c-13865957895c` | read | View reviews for a workload and recommendations linked to them. |
| App Compliance Automation Reader | `ffc6bbe0-e443-4c3b-bf54-26581bb2f78e` | read | Allows read-only access to App Compliance Automation tool for Microsoft 365 |
| Application Insights Component Contributor | `ae349356-3a1b-4a5e-921d-050484c6347e` | manage | Can manage Application Insights components |
| Application Insights Snapshot Debugger | `08954f03-6346-4c2e-81c0-ec3a5cfae23b` | manage | Gives user permission to use Application Insights Snapshot Debugger features |
| Azure Advisor Service Role | `69a41f41-6dce-4ea7-8a34-8e095ddba55c` | manage | Grants permission to delete and write access for suppressions, configurations and assmessments |
| Azure AI Inference Deployment Operator | `3afb7f49-54cb-416e-8c09-6dc049efa503` | manage | Can perform all actions required to create a resource deployment within a resource group. |
| Azure Center for SAP solutions Management role | `6d949e1d-41e2-46e3-8920-c6e4f31a8310` | read | This role has permissions which allow users to register existing systems, view and manage systems. |
| Azure Center for SAP solutions Service role for management | `0105a6b0-4bb9-43d2-982a-12806f9faddb` | read | This role has permissions that the user assigned managed identity must have to enable registration for the existing systems. |
| Azure Deployment Stack Contributor | `bf7f8882-3383-422a-806a-6526c631a88a` | manage | Allows a user to manage deployment stacks, but cannot create or delete deny assignments within the deployment stack. |
| Azure Deployment Stack Owner | `adb29209-aa1d-457b-a786-c913953d2891` | manage | Allows a user to manage deployment stacks, including those with deny assignments. |
| Azure Programmable Connectivity Gateway User | `609c0c20-e0a0-4a71-b99f-e7e755ac493d` | manage | Allows access to all Gateway dataplane APIs. |
| Azure VM Managed identities restore Contributor | `6ae96244-5829-4925-a7d3-5975537d91dd` | read | Azure VM Managed identities restore Contributors are allowed to perform Azure VM Restores with managed identities both user and system |
| Connected Cluster Managed Identity CheckAccess Reader | `65a14201-8f6c-4c28-bec4-12619c5a9aaa` | read | Built-in role that allows a Connected Cluster managed identity to call the checkAccess API |
| Contributor | `b24988ac-6180-42a0-ab88-20f7382dd24c` | manage | Grants full access to manage all resources, but does not allow you to assign roles in Azure RBAC, manage assignments in Azure Blueprints, or share image galleries. |
| Data Boundary Tenant Administrator | `d1a38570-4b05-4d70-b8e4-1100bcf76d12` | manage | Allows tenant level administration for data boundaries. |
| Defender Unified RBAC Authorization Manager | `1fd5d8bf-9037-4ede-89bf-680f798e2765` | read | Defender Unified RBAC Authorization Manager. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Defender Unified RBAC Authorization Reader | `ca62263b-07d5-4b48-b437-088803f5c2ff` | read | Defender Unified RBAC Authorization Reader. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Hierarchy Settings Administrator | `350f8d15-c687-4448-8ae1-157740a3936d` | manage | Allows users to edit and delete Hierarchy Settings |
| Locks Contributor | `28bf596f-4eb7-45ce-b5bc-6cf482fec137` | manage | Can Manage Locks Operations. |
| Management Group Contributor | `5d58bcaf-24a5-4b20-bdb6-eed9f69fbe4c` | manage | Management Group Contributor Role |
| Management Group Reader | `ac63b705-f282-497d-ac71-919bf39d939d` | read | Management Group Reader Role |
| Microsoft.Edge Winfields federated subscription read access role | `83ee7727-862c-4213-8ed8-2ce6c5d69a40` | read | Microsoft.Edge Winfields role for read access on federated subscriptions |
| Monitoring Metrics Publisher | `3913510d-42f4-4e42-8a64-420c390055eb` | manage + data | Enables publishing metrics against Azure resources |
| Owner | `8e3af657-a8ff-443c-a75c-2fe8c4bcb635` | manage, assigns roles | Grants full access to manage all resources, including the ability to assign roles in Azure RBAC. |
| Reader | `acdd72a7-3385-48ef-bd42-f606fba81ae7` | read | View all resources, but does not allow you to make any changes. |
| Role Based Access Control Administrator | `f58310d9-a9f6-439a-9e8d-f62e7b41a168` | manage, assigns roles | Manage access to Azure resources by assigning roles using Azure RBAC. This role does not allow you to manage access using other ways, such as Azure Policy. |
| Service Health Billing Reader | `32c34659-0f83-4a4c-80f2-63a244f8ae0b` | manage | Grants permissions to view billing information present in service health events |
| Service Health Security Reader | `1a928ab0-1fee-43cf-9266-f9d8c22a8ddb` | manage | Grants permissions to view sensitive security information present in service health events |
| Support Request Contributor | `cfd33db0-3dd1-45e3-aa9d-cdbdf3b6f24e` | manage | Lets you create and manage Support requests |
| Tag Contributor | `4a9ae827-6dc8-4573-8ac7-8239d42aa03f` | manage | Lets you manage tags on entities, without providing access to the entities themselves. |
| Template Spec Contributor | `1c9b6475-caf0-4164-b5a1-2142a7116f4b` | manage | Allows full access to Template Spec operations at the assigned scope. |
| Template Spec Reader | `392ae280-861d-42bd-9ea5-08ee6d83b80e` | read | Allows read access to Template Specs at the assigned scope. |
| User Access Administrator | `18d7d88d-d35e-4fb5-a5c3-7773c20a72d9` | manage, assigns roles | Lets you manage user access to Azure resources. |
| Windows365SubscriptionReader | `3d55a8f6-4133-418d-8051-facdb1735758` | read | Read subscriptions, images, azure firewalls. This role is used in Windows365 scenarios. |
| Workbook Contributor | `e8ddcd69-c73f-4f9f-9844-4100522f16ad` | manage | Can save shared workbooks. |
| Workbook Reader | `b279062a-9be3-42a0-92ae-8b3cf002ec4d` | read | Can read workbooks. |

### Anyscale.Platform (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Anyscale Platform Administrator Role | `3e9f3756-203e-4734-a0b8-4b68691ffae3` | manage + data | Provides full access to Anyscale Cloud and resources as well as admin features such as usage and resource notifications. |
| Anyscale Platform Contributor Role | `6d461258-d39c-46cc-8ca1-cab4120979d8` | manage + data | Grants read/write access to Anyscale Cloud and resources |
| Anyscale Platform Reader Role | `ab24b16e-fd5d-41b5-839e-6c6d2ad32363` | data | Read access to Anyscale Cloud and resources |

### ArizeAi.ObservabilityEval (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| ArizeAi.ObservabilityEval Contributor Role | `dca88c6f-5090-44cd-a0ff-a88f337b12a5` | manage | Provides access to all ArizeAi.ObservabilityEval related operations |

### Astronomer.Astro (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Astronomer Astro Contributor | `a6a9a135-9048-45df-b559-a90bb025e92f` | manage | Provides access to Astronomer.Astro Control Plane Operations |

### Commvault.ContentStore (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Commvault Contributor | `222f0527-8571-4054-955d-aae12f1d09d6` | manage | Provides access to Commvault ContentStore Control Plane Operations |

### Dell.Storage (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr Dell Owner role | `d683b71b-2b91-4fc1-a43e-b53b3d85bed9` | manage | Provides access to all Dell related operations |

### Dynatrace.Observability (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr Dynatrace Contributor | `fa96a588-3fac-4adb-bfb2-f8404ece07e0` | manage | Provides access to Dynatrace Control Plane Operations |

### Informatica.DataManagement (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Informatica DataManagement Contributor role | `2e481b5d-5af3-463b-8b01-f9c948aaf0c5` | manage | Informatica DataManagement Provider role to manage organizations and child resource. |

### LambdaTest.HyperExecute (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| LambdaTest.HyperExecute Contributor Role | `44a00263-b2a0-45d5-a618-5d8d11709349` | manage | Provides access to all LambdaTest.HyperExecute related operations |

### Microsoft.AAD (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| HDInsight Domain Services Contributor | `8d8d5a11-05d3-4bda-a417-a08778121c7c` | manage | Can Read, Create, Modify and Delete Domain Services related operations needed for HDInsight Enterprise Security Package |

### Microsoft.AgFoodPlatform (12)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| AgFood Platform Dataset Admin | `a8d4b70f-0fb9-4f72-b267-b87b2f990aec` | data | Provides access to Dataset APIs |
| AgFood Platform Sensor Partner Contributor | `6b77f0a0-0d89-41cc-acd1-579c22c17a67` | data | Provides contribute access to manage sensor related entities in AgFood Platform Service |
| AgFood Platform Service Admin | `f8da80de-1ff9-4747-ad80-a19b7f6079e3` | data | Provides admin access to AgFood Platform Service |
| AgFood Platform Service Contributor | `8508508a-4469-4e45-963b-2518ee0bb728` | data | Provides contribute access to AgFood Platform Service |
| AgFood Platform Service Reader | `7ec7ccdc-f61e-41fe-9aaf-980df0a44eba` | data | Provides read access to AgFood Platform Service |
| Bayer Ag Powered Services Crop Id Solution User Role | `39138f76-04e6-41f0-ba6b-c411b59081a9` | data | Provide access to Crop Id Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services CWUM Solution | `a9b99099-ead7-47db-8fcf-072597a61dfa` | data | Provide access to CWUM Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services Field Imagery Solution Service Role | `1af232de-e806-426f-8ca1-c36142449755` | data | Provide access to Field Imagery Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services GDU Solution | `c4bc862a-3b64-4a35-a021-a380c159b042` | data | Provide access to GDU Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services Historical Weather Data Solution User Role | `b5b192c1-773c-4543-bfb0-6c59254b74a9` | data | Provide access to Historical Weather Data Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services Imagery Solution | `ef29765d-0d37-4119-a4f8-f9f9902c9588` | data | Provide access to Imagery Solution by Bayer Ag Powered Services |
| Bayer Ag Powered Services Smart Boundary Solution User Role | `539283cd-c185-4a9a-9503-d35217a1db7b` | data | Provide access to Smart Boundary Solution by Bayer Ag Powered Services |

### Microsoft.AlertsManagement (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Foundry Owner | `c883944f-8b7b-4483-af10-35834be79c4a` | manage + data, assigns roles | Grants full to manage Foundry project and accounts. Grants reader access to Foundry projects, reader access to Foundry accounts, and data actions for a Foundry project. |
| Issue Contributor | `8d7ecc5c-f27b-43cf-883f-46409d445502` | manage | Can read all issues data and update issues settings. |
| Monitoring Contributor | `749f88d5-cbae-40b8-bcfc-e573ddc772fa` | manage | Can read all monitoring data and update monitoring settings. |
| Monitoring Policy Contributor | `47be4a87-7950-4631-9daf-b664a405f074` | manage | Allows read access to all monitoring data, update permissions for monitoring settings and permissions to deploy and remediate Azure Monitor alert policies. |

### Microsoft.AnyBuild (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| AnyBuild Builder | `a2138dac-4907-4679-a376-736901ed8ad8` | data | Basic user role for AnyBuild. This role allows listing of agent information and execution of remote build capabilities. |

### Microsoft.ApiCenter (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure API Center Compliance Manager | `ede9aaa3-4627-494e-be13-4aa7c256148d` | manage | Allows managing API compliance in Azure API Center service. |
| Azure API Center Credential Access Reader | `1df7cd83-1d3f-41df-95b0-53b30d963369` | data | Allows for access to Azure API Center data plane get credentials operations. |
| Azure API Center Data Reader | `c7244dfb-f447-457d-b2ba-3999044d1706` | data | Allows for access to Azure API Center data plane read operations. |
| Azure API Center Service Contributor | `dd24193f-ef65-44e5-8a7e-6fa6e03f7713` | manage | Allows managing Azure API Center service. |
| Azure API Center Service Reader | `6cba8790-29c5-48e5-bab1-c7541b01cb04` | manage | Allows read-only access to Azure API Center service. |

### Microsoft.ApiManagement (11)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| API Management Developer Portal Content Editor | `c031e6a8-4391-4de0-8d69-4706a7ed3729` | manage | Can customize the developer portal, edit its content, and publish it. |
| API Management Service Contributor | `312a565d-c81f-4fd8-895a-4e21e48d571c` | manage | Can manage service and the APIs |
| API Management Service Operator Role | `e022efe7-f5ba-4159-bbe4-b44f577e9b61` | manage | Can manage service but not the APIs |
| API Management Service Reader Role | `71522526-b88f-4d52-b57f-d31fc3546d0d` | manage | Read-only access to service and APIs |
| API Management Service Workspace API Developer | `9565a273-41b9-4368-97d2-aeb0c976a9b3` | manage | Has read access to tags and products and write access to allow: assigning APIs to products, assigning tags to products and APIs. This role should be assigned on the service scope. |
| API Management Service Workspace API Product Manager | `d59a3e9c-6d52-4a5a-aeed-6bf3cf0e31da` | manage | Has the same access as API Management Service Workspace API Developer as well as read access to users and write access to allow assigning users to groups. This role should be assigned on the service scope. |
| API Management Workspace API Developer | `56328988-075d-4c6a-8766-d93edd6725b6` | manage | Has read access to entities in the workspace and read and write access to entities for editing APIs. This role should be assigned on the workspace scope. |
| API Management Workspace API Product Manager | `73c2c328-d004-4c5e-938c-35c6f5679a1f` | manage | Has read access to entities in the workspace and read and write access to entities for publishing APIs. This role should be assigned on the workspace scope. |
| API Management Workspace Contributor | `0c34c906-8d99-4cb7-8bb7-33f5b0a1a799` | manage | Can manage the workspace and view, but not modify its members. This role should be assigned on the workspace scope. |
| API Management Workspace Reader | `ef1c2c96-4a77-49e8-b9a4-6179fe1d2fd2` | read | Has read-only access to entities in the workspace. This role should be assigned on the workspace scope. |
| Defender API Security | `6f91a4f9-10ee-4b95-b8cd-96ee73c5968d` | manage | Grants Microsoft Defender for Cloud access to computes to provide API security |

### Microsoft.App (20)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure ContainerApps Session Executor | `0fb8eba5-a2bb-4abe-b1c1-49dfad359bb0` | manage + data | Create and execute sessions in a sessionPool |
| Container Apps ConnectedEnvironments Contributor | `6f4fe6fc-f04f-4d97-8528-8bc18c848dca` | manage | Full management of Container Apps ConnectedEnvironments, including creation, deletion, and updates. |
| Container Apps ConnectedEnvironments Reader | `d5adeb5b-107f-4aca-99ea-4e3f4fc008d5` | manage | Read access to Container Apps ConnectedEnvironments. |
| Container Apps Contributor | `358470bc-b998-42bd-ab17-a7e34c199c0f` | manage | Full management of Container Apps, including creation, deletion, and updates. |
| Container Apps Jobs Contributor | `4e3d2b60-56ae-4dc6-a233-09c8e5a82e68` | manage | Full management of Container Apps jobs, including creation, deletion, and updates. |
| Container Apps Jobs Operator | `b9a307c4-5aa3-4b52-ba60-2b17c136cd7b` | manage + data | Read, start, and stop Container Apps jobs. |
| Container Apps Jobs Reader | `edd66693-d32a-450b-997d-0158c03976b0` | read | Read access to ContainerApps jobs |
| Container Apps ManagedEnvironments Contributor | `57cc5028-e6a7-4284-868d-0611c5923f8d` | manage | Full management of Container Apps ManagedEnvironments, including creation, deletion, and updates. |
| Container Apps ManagedEnvironments Reader | `1b32c00b-7eff-4c22-93e6-93d11d72d2d8` | manage | Read access to ContainerApps managedenvironments. |
| Container Apps Operator | `f3bd1b5c-91fa-40e7-afe7-0c11d331232c` | manage + data | Read, logstream and exec into Container Apps. |
| Container Apps SandboxGroup Contributor | `11b23f7a-6229-4518-88db-0576f10dd2a0` | manage | Full management of Container Apps Sandbox Groups, including creation, deletion, and updates. |
| Container Apps SandboxGroup Data Owner | `c24cf47c-5077-412d-a19c-45202126392c` | data | Grants ownership of Container Apps Sandbox Group data in the group, including sandboxes, disk images, volumes, secrets, and all associated operations. |
| Container Apps SessionPools Contributor | `f7669afb-68b2-44b4-9c5f-6d2a47fddda0` | manage | Full management of Container Apps SessionPools, including creation, deletion, and updates. |
| Container Apps SessionPools Reader | `af61e8fc-2633-4b95-bed3-421ad6826515` | manage | Read access to ContainerApps sessionpools. |
| ContainerApp Reader | `ad2dd5fb-cd4b-4fd4-a9b6-4fed3630980b` | manage | View all containerapp resources, but does not allow you to make any changes. |
| Logic Apps Hybrid Contributor | `32109304-a0e2-4d64-bd07-b23ac5efbe43` | manage | Full management of Logic Apps Hybrid, including creation, deletion, and updates. |
| SRE Agent Administrator | `e79298df-d852-4c6d-84f9-5d13249d1e55` | manage + data | Full control of the agent—manage chats, incident response plans, and agent run modes; approve and execute commands. |
| SRE Agent Author | `eb64ab4c-23eb-4f63-a9c2-27da365f04e7` | data | Allows users to add custom features to the SRE Agent using incident handlers and extended agents. |
| SRE Agent Reader | `a4b156ac-253f-4a1a-9851-96d62b71b047` | data | Grants read-only access to all SRE Agent data, including chats, incidents, logs, and configurations. Does not permit interaction with the agent. |
| SRE Agent Standard User | `2d84a65a-63b2-4343-bbb6-31105d857bc1` | data | Grants access to interact with the SRE Agent to triage incidents and run diagnostics. |

### Microsoft.AppConfiguration (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| App Configuration Contributor | `fe86443c-f201-4fc4-9d2a-ac61149fbda0` | manage | Grants permission for all management operations, except purge, for App Configuration resources. This role does not grant access to data plane resources such as key-values, snapshots, and feature flags. |
| App Configuration Data Owner | `5ae67dd6-50cb-40e7-96ff-dc2bfa4b606b` | data | Allows full access to App Configuration data. |
| App Configuration Data Reader | `516239f1-63e1-4d78-a4de-a74fb236a071` | data | Allows read access to App Configuration data. |
| App Configuration Reader | `175b81b9-6e0d-490a-85e4-0d422273c10c` | read | Grants permission for read operations for App Configuration resources. This role does not grant access to data plane resources such as key-values, snapshots, and feature flags. |

### Microsoft.AppLink (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Kubernetes Application Network Contributor Role | `852e55ca-96ce-48b0-abca-2cd74d9042ca` | manage | Grant read, write and delete access to Azure Kubernetes Application Network |

### Microsoft.AppPlatform (15)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Spring Apps Application Configuration Service Config File Pattern Reader Role | `25211fc6-dc78-40b6-b205-e4ac934fd9fd` | data | Read content of config file pattern for Application Configuration Service in Azure Spring Apps |
| Azure Spring Apps Application Configuration Service Log Reader Role | `6593e776-2a30-40f9-8a32-4fe28b77655d` | data | Read real-time logs for Application Configuration Service in Azure Spring Apps |
| Azure Spring Apps Connect Role | `80558df3-64f9-4c0f-b32d-e5094b036b0b` | data | Azure Spring Apps Connect Role |
| Azure Spring Apps Job Execution Instance List Role | `91422e52-bb88-4415-bb4a-90f5b71f6dcb` | data | List instances for job executions in Azure Spring Apps |
| Azure Spring Apps Job Log Reader Role | `b459aa1d-e3c8-436f-ae21-c0531140f43e` | data | Read real-time logs for jobs in Azure Spring Apps |
| Azure Spring Apps Managed Components Log Reader Role | `52fd16bd-6ed5-46af-9c40-29cbd7952a29` | data | Read real-time logs for all managed components in Azure Spring Apps |
| Azure Spring Apps Remote Debugging Role | `a99b0159-1064-4c22-a57b-c9b3caa1c054` | data | Azure Spring Apps Remote Debugging Role |
| Azure Spring Apps Service Owner | `4037dd68-1cc7-4a64-8765-3a79963a9940` | manage + data | Full access to Azure Spring Apps Service REST APIs |
| Azure Spring Apps Spring Cloud Config Server Log Reader Role | `74252426-c508-480e-9345-4607bbebead4` | data | Read real-time logs for Spring Cloud Config Server in Azure Spring Apps |
| Azure Spring Apps Spring Cloud Gateway Log Reader Role | `4301dc2a-25a9-44b0-ae63-3636cf7f2bd2` | data | Read real-time logs for Spring Cloud Gateway in Azure Spring Apps |
| Azure Spring Cloud Config Server Contributor | `a06f5c24-21a7-4e1a-aa2b-f19eb6684f5b` | data | Allow read, write and delete access to Azure Spring Cloud Config Server |
| Azure Spring Cloud Config Server Reader | `d04c6db6-4947-4782-9e91-30a88feb7be7` | data | Allow read access to Azure Spring Cloud Config Server |
| Azure Spring Cloud Data Reader | `b5537268-8956-4941-a8f0-646150406f0c` | data | Allow read access to Azure Spring Cloud Data |
| Azure Spring Cloud Service Registry Contributor | `f5880b48-c26d-48be-b172-7927bfa1c8f1` | data | Allow read, write and delete access to Azure Spring Cloud Service Registry |
| Azure Spring Cloud Service Registry Reader | `cff1b556-2399-4e7e-856d-a8f754be7b65` | data | Allow read access to Azure Spring Cloud Service Registry |

### Microsoft.Approvals (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft Approvals Request User | `0343f3e8-01ac-4bb8-8f93-78b1d31ba64b` | manage | Requests approval workflow execution for resource changes. |
| Microsoft Approvals Service Operator | `98d40527-c073-4096-943a-dd593105ca9c` | manage | Performs Approvals service-level management operations including service onboarding and configuration. |
| Microsoft Approvals Workflow Contributor | `92318126-08be-45d0-a1b2-532e6c7d52ce` | manage | Performs approval workflow management operations including workflow creation, execution and deletion. |

### Microsoft.ArcContainerStorage (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Arc Container Storage Contributor | `ee99642a-225b-4fe8-a771-9d9036053e87` | manage | Create, read, modify, and delete Arc Container Storage resources on connected clusters. This role is in preview and subject to change. |

### Microsoft.Attestation (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Attestation Contributor | `bbf86eb8-f7b4-4cce-96e4-18cddf81d86e` | manage | Can read write or delete the attestation provider instance |
| Attestation Reader | `fd1bd22b-8476-40bc-a0bc-69b95687b9f3` | read | Can read the attestation provider properties |

### Microsoft.Automanage (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Automanage Contributor | `8d6517c1-e434-405c-9f3f-e0ae65085d76` | manage | Azure Automanage Contributor |

### Microsoft.Automation (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Automation Contributor | `f353d9bd-d4a6-484e-a77a-8050b599b867` | manage | Manage azure automation resources and other resources using azure automation. |
| Automation Job Operator | `4fe576fe-1146-4730-92eb-48519fa6bf9f` | manage | Create and Manage Jobs using Automation Runbooks. |
| Automation Operator | `d3881f73-407a-4167-8283-e981cbba0404` | manage | Automation Operators are able to start, stop, suspend, and resume jobs |
| Automation Runbook Operator | `5fb5aef8-1081-4b8e-bb16-9d5d0385bab5` | manage | Read Runbook properties - to be able to create Jobs of the runbook. |

### Microsoft.AutonomousDevelopmentPlatform (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Autonomous Development Platform Data Contributor (Preview) | `b8b15564-4fa6-4a59-ab12-03e1d9594795` | data | Grants permissions to upload and manage new Autonomous Development Platform measurements. |
| Autonomous Development Platform Data Owner (Preview) | `27f8b550-c507-4db9-86f2-f4b8e816d59d` | data | Grants full access to Autonomous Development Platform data. |
| Autonomous Development Platform Data Reader (Preview) | `d63b75f7-47ea-4f27-92ac-e0d173aaf093` | data | Grants read access to Autonomous Development Platform data. |

### Microsoft.AwsConnector (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Aws Connector contributor role | `98c206fe-ea1b-4578-93f8-83a99a5628fc` | manage | Microsoft.AwsConnector contributor role |

### Microsoft.AzureActiveDirectory (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Associated Billing Accounts Reader | `d6c7ff7d-dd03-45a8-af9c-2a825e11bf9f` | read | Allows users to list all the associated billing accounts for their tenant. |
| Tenant Contributor | `0a7c2fa1-6f28-41a4-86b8-e74937c63222` | manage | Allows users to create and manage Entra ID Tenants. |

### Microsoft.AzureArcData (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Connected SQL Server Onboarding | `e8113dce-c529-4d33-91fa-e9b972617508` | manage | Microsoft.AzureArcData service role to access the resources of Microsoft.AzureArcData stored with RPSAAS. |
| Azure Hybrid Database Administrator - Read Only Service Role | `5d9c6a55-fc0e-4e21-ae6f-f7b095497342` | manage | Read only access to Azure hybrid database services resources. |
| Migrate Arc Discovery Reader - Preview | `5d5dddae-e124-4753-972d-aae60b37deb4` | manage | Read metadata of Azure Arc enabled server resources and metadata, performance and migration suitability of Arc enabled SQL server resources. Users creating Azure Migrate project that uses Arc resource discovery require this role on Arc scope of the project. To enable periodic sync, Azure Migrate project managed identity must be assigned this role. This role is in preview and subject to change. |

### Microsoft.AzureBusinessContinuity (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Business Continuity DUPI Reader | `f4eb044f-76b9-47af-92f9-1d95c4c14ab5` | read | Lets you view Deleted Unified Protected items in Azure Business Continuity Center. |
| Azure Business Continuity UPI Reader | `3b5a0aa9-eccd-48dc-9011-f2fd03b5e5f9` | read | Lets you view Unified Protected items in Azure Business Continuity Center. |

### Microsoft.AzureContextCache (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Context Cache Administrator | `b0ffeab8-d678-4570-b532-ce96bf97b032` | manage | Provides full to manage all Azure Context Cache resources. This role is in preview and subject to change. |
| Context Cache Container Contributor | `646a9378-973f-42fd-927f-62d1c4381f50` | manage | Allows creating and managing Azure Context Cache Container resource. This role is in preview and subject to change. |

### Microsoft.AzureDataTransfer (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Data Transfer Owner | `eded264d-1796-4e25-8500-a78427f8a316` | manage | Create, read, modify, and delete pipelines, connections, and flows in Azure Data Transfer. Also perform any appropriate control plane operations for managing Azure Data Transfer resources. |

### Microsoft.AzureFleet (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Compute Fleet Contributor | `2bed379c-9fba-455b-99e4-6b911073bcf2` | manage | Allows users to manage Compute Fleet resources. |

### Microsoft.AzureResilienceManagement (14)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Resilience Management Drills Administrator | `c914561b-1575-4601-af9c-a1356bf59818` | manage, assigns roles | Administrator Role of Azure Resilience Management Drills Service |
| Azure Resilience Management Drills Contributor | `e131102b-11a5-4ff4-8508-ed922132b74c` | manage | Contributor Role of Azure Resilience Management Drills Service |
| Azure Resilience Management Drills Operator | `ff09793b-be48-49f6-ad96-70d32039c0b9` | manage | Operator Role of Azure Resilience Management Drills Service |
| Azure Resilience Management Drills Reader | `d2e8fe82-9212-490f-af3e-34bb52d87d3d` | manage | Reader Role of Azure Resilience Management Drills Service |
| Azure Resilience Management Goals Administrator | `a2b7cc47-30ec-462f-a2f4-9ac6e1c266af` | manage, assigns roles | This role allows users to view, assign and delete resiliency goals for the service group, as well as modify the list of service group members that get evaluated against the goal. This role also allows a user to assign goal related permissions to other users. |
| Azure Resilience Management Goals Contributor | `3910633d-19d0-4d31-b5e6-4f3101b137b9` | manage | This role allows users to view, assign and delete resiliency goals for the service group, as well as modify the list of service group members that get evaluated against the goal. |
| Azure Resilience Management Goals Reader | `39ea2c4e-798a-4469-b81d-65dc7c54cbdb` | read | This role allows users to view the resiliency goals for the service group, as well as view the list of service group members that are being evaluated against the goal. |
| Azure Resilience Management Recovery Administrator | `481d9636-d9f0-468b-b93d-6056318e6f36` | manage, assigns roles | Administrator Role of Azure Resilience Management Recovery Service |
| Azure Resilience Management Recovery Contributor | `4c7fd853-7345-4453-babd-e9481e9b460b` | manage | Contributor Role of Azure Resilience Management Recovery Service |
| Azure Resilience Management Recovery Operator | `517781b0-5ad4-4418-94d5-f2421834b586` | manage | Operator Role of Azure Resilience Management Recovery Service |
| Azure Resilience Management Recovery Reader | `8210e6a3-4e4c-4e1a-bd83-ef8bac788a45` | manage | Reader Role of Azure Resilience Management Recovery Service |
| Azure Resilience Management Usage Administrator | `b66c1f7c-c685-40d6-b8b8-64b8230febf4` | manage | Administrator Role of Azure Resilience Management Usage |
| Azure Resilience Management Usage Contributor | `5ca51376-e049-4302-abcc-64c588049c59` | manage | Contributor Role of Azure Resilience Management Usage |
| Azure Resilience Management Usage Reader | `b130f7de-5374-4e3d-ada8-bae6e49114b9` | read | Reader Role of Azure Resilience Management Usage |

### Microsoft.AzureSphere (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Sphere Contributor | `8b9dfcab-4b77-4632-a6df-94bd07820648` | manage | Allows user read and write access to Azure Sphere resources. |
| Azure Sphere Owner | `5a382001-fe36-41ff-bba4-8bf06bd54da9` | manage, assigns roles | Allows user read and write access to Azure Sphere resources and RBAC configuration, includes an ABAC condition to constrain role assignments. |
| Azure Sphere Publisher | `6d994134-994b-4a59-9974-f479f0b227fb` | manage | Allows user to read and download Azure Sphere resources and upload images. |
| Azure Sphere Reader | `c8ae6279-5a0b-4cb2-b3f0-d4d62845742c` | manage | Allows user to read Azure Sphere resources. |

### Microsoft.AzureStack (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Stack Hub Linked Subscriptions role | `17e4de9d-139f-4531-b521-20804c310cf8` | manage | Microsoft.AzureStack Linked Subscriptions role. |
| Azure Stack Hub registration role | `9a0e5da3-6c70-4a35-b13a-715cd5a7919a` | manage | Microsoft.AzureStack registration role. |
| Azure Stack Registration Owner | `6f12a6df-dd06-4f3e-bcb1-ce8be600526a` | manage | Lets you manage Azure Stack registrations. |

### Microsoft.AzureStackHCI (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Edge On-Site Deployment Manager | `78739afa-3ece-4d6b-90ba-762fdccd7438` | read | Grants you access to take actions as an on-site person to assist in the provisioning of an edge device |
| Azure Local Migrate Execute Expert | `1cfa4eac-9a23-481c-a793-bfb6958e836c` | manage, assigns roles | Grants restricted access on an Azure Local based Azure Migrate project to only perform migration related operations, including replication, execution of migrations, tracking and monitoring of migration progress, and initiation of agentless migrations. |
| Azure Stack HCI VM Reader | `4b3fe76c-f777-4d24-a2d7-b027b0f7b273` | manage | Grants permissions to view VMs |
| Microsoft.AzureStackHCI Device Pool Manager | `adc3c795-c41e-4a89-a478-0b321783324c` | manage | Microsoft.AzureStackHCI Device Pool Manager |
| Microsoft.AzureStackHCI EdgeMachine Reader | `5f569efd-4da5-4123-99cd-d42fbb2a836e` | manage | Microsoft.AzureStackHCI EdgeMachine Reader |
| Provisioned Machine Admin | `97922edc-56af-49a9-8996-4679a6e10e68` | manage | Grants full access to Azure Stack HCI Provisioned Machine resources, including disk management, device reset, deletion, and the ability to assign others as Provisioned Machine Reader and/or Contributor |
| Provisioned Machine Contributor | `dab09fbf-28d0-4b30-b97e-d2a0f680847a` | manage | Grants permissions to manage Azure Stack HCI Provisioned Machine resources, excluding disk management, device reset, and resource deletion |
| Provisioned Machine Reader | `cc733c34-b633-4850-8d77-77aa26638325` | read | Grants read-only access to Azure Stack HCI Provisioned Machine resources |

### Microsoft.Batch (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Batch Account Contributor | `29fe4964-1e60-436b-bd3a-77fd4c178b3c` | manage + data | Grants full access to manage all Batch resources, including Batch accounts, pools and jobs. |
| Azure Batch Account Reader | `11076f67-66f6-4be0-8f6b-f0609fd05cc9` | data | Lets you view all resources including pools and jobs in the Batch account. |
| Azure Batch Data Contributor | `6aaa78f1-f7de-44ca-8722-c64a23943cae` | manage + data | Grants permissions to manage Batch pools and jobs but not to modify accounts. |
| Azure Batch Job Submitter | `48e5e92e-a480-4e71-aa9c-2778f4c13781` | manage + data | Lets you submit and manage jobs in the Batch account. |

### Microsoft.BigAnalytics (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Data Lake Analytics Developer | `47b7735b-770e-4598-a7da-8b91488b4c88` | manage | Lets you submit, monitor, and manage your own jobs but not create or delete Data Lake Analytics accounts. |

### Microsoft.Billing (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Billing Reader | `fa23ad8b-c56e-40d8-ac0c-ce449e1d2c64` | manage | Allows read access to billing data |
| Cost Management Contributor | `434105ed-43f6-45c7-a02f-909b2ba83430` | manage | Can view costs and manage cost configuration (e.g. budgets, exports) |
| Cost Management Reader | `72fafb9e-0641-4937-9268-a91bfd8191a3` | manage | Can view cost data and configuration (e.g. budgets, exports) |

### Microsoft.Bing (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Grounding with Bing User | `2016c9ed-c18d-4120-93d7-178e583efe92` | data | Enable Approved Microsoft Applications to connect to Bing to retrieve and ground responses using real-time data |

### Microsoft.BizTalkServices (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| BizTalk Contributor | `5e3c6656-6cfa-4708-81fe-0de47ac73342` | manage | Lets you manage BizTalk services, but not access to them. |

### Microsoft.Blockchain (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Blockchain Member Node Access (Preview) | `31a002a1-acaf-453e-8a5b-297c9ca1ea24` | data | Allows for access to Blockchain Member nodes |

### Microsoft.Blueprint (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Blueprint Contributor | `41077137-e803-4205-871c-5a86e6a753b4` | manage | Can manage blueprint definitions, but not assign them. |
| Blueprint Operator | `437d2ced-4a38-4302-8479-ed2bcb43d090` | manage | Can assign existing published blueprints, but cannot create new blueprints. NOTE: this only works if the assignment is done with a user-assigned managed identity. |

### Microsoft.BotService (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Bot Service Contributor Role | `9fc6112f-f48e-4e27-8b09-72a5c94e4ae9` | manage | To perform actions on the bots by copilot studio platform and extensibility team |

### Microsoft.Cache (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure AI Enterprise Network Connection Approver | `b556d68e-0be0-4f35-a333-ad7ee1ce17ea` | manage | Can approve private endpoint connections to Azure AI common dependency resources |
| Azure Managed Redis Contributor | `3015e5ed-6856-4ab3-b2f0-b8492aa30ca6` | manage | Lets you manage Azure Managed Redis resources, but not access the data stored in them. |
| Azure Managed Redis Reader | `f287ba2f-f923-4464-a5bd-721c3951d32d` | read | Read Azure Managed Redis resources and their configuration. Cannot modify resources, retrieve access keys, or read data stored in the cache. |
| Redis Cache Contributor | `e0f68234-74aa-48ed-b826-c38b57376e17` | manage | Create and manage Azure Cache for Redis resources. Cannot read or write data stored in the cache. |

### Microsoft.Capacity (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Savings plan Purchaser | `3d24a3a0-c154-4f6f-a5ed-adc8e01ddb74` | manage | Lets you purchase savings plans |

### Microsoft.Carbon (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Carbon Optimization Reader | `fa0d39e6-28e5-40cf-8521-1eb320653a4c` | manage | Allow read access to Azure Carbon Optimization data |

### Microsoft.Cdn (9)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Front Door Domain Contributor | `0ab34830-df19-4f8c-b84e-aa85b8afa6e8` | manage | For internal use within Azure. Can manage Azure Front Door domains, but can't grant access to other users. |
| Azure Front Door Domain Reader | `0f99d363-226e-4dca-9920-b807cf8e1a5f` | read | For internal use within Azure. Can view Azure Front Door domains, but can't make changes. |
| Azure Front Door Profile Reader | `662802e2-50f6-46b0-aed2-e834bacc6d12` | manage | Can view AFD standard and premium profiles and their endpoints, but can't make changes. |
| Azure Front Door Secret Contributor | `3f2eb865-5811-4578-b90a-6fc6fa0df8e5` | manage | For internal use within Azure. Can manage Azure Front Door secrets, but can't grant access to other users. |
| Azure Front Door Secret Reader | `0db238c4-885e-4c4f-a933-aa2cef684fca` | read | For internal use within Azure. Can view Azure Front Door secrets, but can't make changes. |
| CDN Endpoint Contributor | `426e0c7f-0c7e-4658-b36f-ff54d6c29b45` | manage | Can manage CDN endpoints, but can't grant access to other users. |
| CDN Endpoint Reader | `871e35f6-b5c1-49cc-a043-bde969a0f2cd` | manage | Can view CDN endpoints, but can't make changes. |
| CDN Profile Contributor | `ec156ff8-a8d1-4d15-830c-5b80698ca432` | manage | Can manage CDN and Azure Front Door standard and premium profiles and their endpoints, but can't grant access to other users. |
| CDN Profile Reader | `8f96442b-4075-438f-813d-ad51ab4019af` | manage | Can view CDN profiles and their endpoints, but can't make changes. |

### Microsoft.ChangeSafety (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Change Safety Contributor | `fdb3df26-8dd6-49ff-9a74-e95dbfadcad3` | manage | Grants access to manage all Microsoft.ChangeSafety resources. |

### Microsoft.Chaos (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Resilience Management Drills Assets Administrator | `5a2ec2f1-2375-4950-9906-59ec1d979249` | manage, assigns roles | This Role grants permissions on the Chaos Subscription to create, read, and delete Resource Groups, Automation Accounts, and Chaos Experiments, and assigns necessary roles to Drill and Chaos MSIs for executing post actions required by Azure Resilience Management Drills. |
| Azure Resilience Management Drills Assets Contributor | `344b740c-5e7c-4d32-89b2-ee3b51cb89bc` | manage | This Role grants permissions on the Chaos Subscription to create, read, and delete Resource Groups, Automation Accounts, and Chaos Experiments for managing chaos engineering workflows required by Azure Resilience Management Drills |
| Azure Resilience Management Drills Target Resource Administrator | `e4c7f620-39b8-4688-bba2-70dd82ef367b` | manage, assigns roles | This role should be assigned at the Service Group Members scope to enable resource read access, manage role assignments, and configure chaos targets and capabilities for fault injection, failover, and other post-fault actions |
| Azure Resilience Management Drills Target Resource Contributor | `82c6a823-ae9c-4b90-b5c5-bff581c45896` | manage | This role should be assigned at the Service Group Members scope to enable resource read access and configure chaos targets and capabilities for fault injection, failover, and other post-fault actions |
| Chaos Studio Experiment Contributor | `7c2e40b7-25eb-482a-82cb-78ba06cb46d5` | manage | Can create, run, and see details for experiments, onboard targets, and manage capabilities. |
| Chaos Studio Operator | `1a40e87e-6645-48e0-b27a-0b115d849a20` | manage | Can run and see details for experiments but cannot create experiments or manage targets and capabilities. |
| Chaos Studio Reader | `29e2da8a-229c-4157-8ae8-cc72fc506b74` | manage | Can view targets, capabilities, experiments, and experiment details. |
| Chaos Studio Target Contributor | `59a618e3-3c9a-406e-9f03-1a20dd1c55f1` | manage | Can onboard targets and manage capabilities but cannot create, run, or see details for experiments |

### Microsoft.ClassicCompute (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Security Manager (Legacy) | `e3d13bf0-dd5a-482e-ba6b-9b8433878d10` | manage | This is a legacy role. Please use Security Administrator instead |

### Microsoft.ClassicNetwork (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Classic Network Contributor | `b34d265f-36f7-4a0d-a4d4-e158ca92e90f` | manage | Lets you manage classic networks, but not access to them. |
| Classic Virtual Machine Contributor | `d73bb868-a0df-4d4d-bd69-98a00b01fccb` | manage | Lets you manage classic virtual machines, but not access to them, and not the virtual network or storage account they’re connected to. |
| CrossConnectionManager | `399c3b2b-64c2-4ff1-af34-571db925b068` | manage | Allows for read, write access to ExpressRoute CrossConnections |
| CrossConnectionReader | `b6ee44de-fe58-4ddc-b5c2-ab174eb23f05` | read | Allows for read access to ExpressRoute CrossConnections |

### Microsoft.ClassicStorage (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Classic Storage Account Contributor | `86e8f5dc-a6e9-4c67-9d15-de283e8eac25` | manage | Lets you manage classic storage accounts, but not access to them. |
| Classic Storage Account Key Operator Service Role | `985d6b00-f706-48f5-a6fe-d0ca12fb668d` | manage | Classic Storage Account Key Operators are allowed to list and regenerate keys on Classic Storage Accounts |

### Microsoft.CloudTest (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| CloudTest Contributor Role | `4e9d0bd4-5aab-4f91-92df-9def33fe287c` | manage | Read, write, delete and perform actions on CloudTest Accounts, CloudTest Pools, 1ES Hosted Pools, 1ES Build Caches and 1ES Images. |
| CloudTest Leased VM Reader | `b1e6a0dd-ea0f-4108-8925-7047693f2cfe` | manage | Can view CloudTest leased VM's credentials |

### Microsoft.CodeSigning (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Artifact Signing Certificate Profile Signer | `2837e146-70d7-4cfd-ad55-7efa6464f958` | manage + data | Sign files with a certificate profile. |
| Artifact Signing Identity Verifier | `4339b7cf-9826-4e41-b4ed-c7f4505dac08` | data | Manage identity or business verification requests. |

### Microsoft.CognitiveSearch (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Cognitive Search Serverless Data Contributor (Deprecated) | `7ac06ca7-21ca-47e3-a67b-cbd6e6223baf` | data | This role has been deprecated |
| Cognitive Search Serverless Data Reader (Deprecated) | `79b01272-bf9f-4f4c-9517-5506269cf524` | data | This role has been deprecated |

### Microsoft.CognitiveServices (38)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Cognitive Services Content Understanding Contributor | `59a2dba3-6303-4fd8-9a2e-8cbb4bdda972` | data | Has access to read, create, update, analyze, and test operations for Azure AI Content Understanding. Can manage analyzers, classifiers, labeling projects, and person directories, but cannot delete analyzers or classifiers, manage role assignments, or list account keys. |
| Cognitive Services Content Understanding Owner | `4b42bd01-da42-4c92-9b07-15ea5bd6a602` | manage + data | Has full access to all Azure AI Content Understanding operations including read, create, update, delete, analyze, and test. Can manage all analyzers, classifiers, labeling projects, and person directories. |
| Cognitive Services Content Understanding Reader | `379c52cb-64de-498c-8b5b-c6170d6c49d4` | data | Has access to read, list, and analyze operations for Azure AI Content Understanding. Can list and view analyzers, classifiers, and person directories, and run analysis and classification jobs, but cannot create, update, or delete resources. |
| Cognitive Services Contributor | `25fbc0a9-bd7c-42a3-aa1a-3b75d497ee68` | manage | Lets you create, read, update, delete and manage keys of Cognitive Services. |
| Cognitive Services Custom Vision Contributor | `c1ff6cc2-c111-46fe-8896-e0ef812ad9f3` | data | Full access to the project, including the ability to view, create, edit, or delete projects. |
| Cognitive Services Custom Vision Deployment | `5c4089e1-6d96-4d2f-b296-c1bc7137275f` | data | Publish, unpublish or export models. Deployment can view the project but can’t update. |
| Cognitive Services Custom Vision Labeler | `88424f51-ebe7-446f-bc41-7fa16989e96c` | data | View, edit training images and create, add, remove, or delete the image tags. Labelers can view the project but can’t update anything other than training images and tags. |
| Cognitive Services Custom Vision Reader | `93586559-c37d-4a6b-ba08-b9f0940c2d73` | data | Read-only actions in the project. Readers can’t create or update the project. |
| Cognitive Services Custom Vision Trainer | `0a5ae4ab-0d65-4eeb-be61-29fc9b54394b` | data | View, edit projects and train the models, including the ability to publish, unpublish, export the models. Trainers can’t create or delete the project. |
| Cognitive Services Data Contributor (Preview) | `19c28022-e58e-450d-a464-0b2a53034789` | data | Allows to call data plane APIs, but not any control plane APIs for Microsoft Cognitive Services. This role is in preview and subject to change. |
| Cognitive Services Data Reader | `b59867f0-fa02-499b-be73-45a86b5b3e1c` | data | Lets you read Cognitive Services data. |
| Cognitive Services Face Contributor | `b5b0c71d-aca9-4081-aee2-9b1bb335fc1a` | data | Full access to perform all Face APIs |
| Cognitive Services Face Recognizer | `9894cab4-e18a-44aa-828b-cb588cd6f2d7` | data | Lets you perform detect, verify, identify, group, and find similar operations on Face API. This role does not allow create or delete operations, which makes it well suited for endpoints that only need inferencing capabilities, following 'least privilege' best practices. |
| Cognitive Services Immersive Reader User | `b2de6794-95db-4659-8781-7e080d3f2b9d` | data | Provides access to create Immersive Reader sessions and call APIs |
| Cognitive Services Language Owner | `f07febfe-79bc-46b1-8b37-790e26e6e498` | manage + data | Has access to all Read, Test, Write, Deploy and Delete functions under Language portal |
| Cognitive Services Language Reader | `7628b7b8-a8b2-4cdc-b46f-e9b35248918e` | data | Has access to Read and Test functions under Language portal |
| Cognitive Services Language Writer | `f2310ca1-dc64-4889-bb49-c8e0fa3d47a8` | data | Has access to all Read, Test, and Write functions under Language Portal |
| Cognitive Services LUIS Owner | `f72c8140-2111-481c-87ff-72b910f6e3f8` | manage + data | Has access to all Read, Test, Write, Deploy and Delete functions under LUIS |
| Cognitive Services LUIS Reader | `18e81cdc-4e98-4e29-a639-e7d10c5a6226` | data | Has access to Read and Test functions under LUIS. |
| Cognitive Services LUIS Writer | `6322a993-d5c9-4bed-b113-e49bbea25b27` | data | Has access to all Read, Test, and Write functions under LUIS |
| Cognitive Services Metrics Advisor Administrator | `cb43c632-a144-4ec5-977c-e80c4affc34a` | data | Full access to the project, including the system level configuration. |
| Cognitive Services Metrics Advisor User | `3b20f47b-3825-43cb-8114-4bd2201156a8` | data | Access to the project. |
| Cognitive Services OpenAI Contributor | `a001fd3d-188f-4b5d-821b-7da978bf7442` | manage + data | Full access including the ability to fine-tune, deploy and generate text |
| Cognitive Services OpenAI User | `5e0bd9bd-7b93-4f28-af87-19fc36ad61bd` | data | Ability to view files, models, deployments. Readers can't make any changes They can inference and create images |
| Cognitive Services QnA Maker Editor | `f4cc2bf9-21be-47a1-bdf1-5c5804381025` | data | Let’s you create, edit, import and export a KB. You cannot publish or delete a KB. |
| Cognitive Services QnA Maker Reader | `466ccd10-b268-4a11-b098-b4849f024126` | data | Let’s you read and test a KB only. |
| Cognitive Services Security Integration Admin | `14f26b53-9d80-4924-8141-f664426a48f6` | manage | Lets you manage safety providers for Cognitive Services. |
| Cognitive Services Speech Contributor | `0e75ca1e-0464-4b4d-8b93-68208a576181` | data | Full access to Speech projects, including read, write and delete all entities, for real-time speech recognition and batch transcription tasks, real-time speech synthesis and long audio tasks, custom speech and custom voice. |
| Cognitive Services Speech User | `f2dc8367-1007-4938-bd23-fe263f013447` | data | Access to the real-time speech recognition and batch transcription APIs, real-time speech synthesis and long audio APIs, as well as to read the data/test/model/endpoint for custom models, but can’t create, delete or modify the data/test/model/endpoint for custom models. |
| Cognitive Services Usages Reader | `bba48692-92b0-4667-a9ad-c31c7b334ac2` | read | Minimal permission to view Cognitive Services usages. |
| Cognitive Services User | `a97b65f3-24c7-4388-baec-2e87135dc908` | manage + data | Lets you read and list keys of Cognitive Services. |
| Defender AI | `6fe711ec-654d-4ef7-8e32-eb7de3d94774` | manage | Service role that provides permissions for Microsoft Defender for AI |
| Defender CSPM | `46023a6a-0702-4cbf-956c-d8c3ac27bc2b` | data | Grants permissions for Microsoft Defender for Cloud CSPM base plan features |
| Foundry Account Owner | `e47c6f54-e4a2-4754-9501-8e0985b135e1` | manage, assigns roles | Grants full access to manage Foundry projects and accounts. Grants conditional assignment of the Foundry User role to other user principles. |
| Foundry Agent Consumer | `eed3b665-ab3a-47b6-8f48-c9382fb1dad6` | data | Allows interacting with Foundry agents at runtime. |
| Foundry Project Manager | `eadc314b-1a2d-4efa-be10-5d325db5065e` | manage + data, assigns roles | Lets you perform developer actions and management actions on Microsoft Foundry Projects. Allows for making role assignments, but limited to Cognitive Service User role. |
| Foundry Project Runtime User | `142bfaed-a13f-4c2d-bed2-6db62c4a1009` | data | Allows interacting with Foundry agents at runtime with minimal required permissions. |
| Foundry User | `53ca6127-db72-4b80-b1b0-d745d6d5456d` | manage + data | Grants reader access to Foundry projects, reader access to Foundry accounts, and data actions for an Foundry project. |

### Microsoft.Communication (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Communication and Email Service Owner | `09976791-48a7-449e-bb21-39d1a415f350` | manage | Create, read, modify, and delete Communications and Email Service resources. |

### Microsoft.Compute (28)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Backup Snapshot Contributor | `afc680e2-a938-412d-b213-9a49efa7fb83` | manage | Provide permissions to backup identity to manage RPC snapshots |
| Azure Batch Service Orchestration Role | `a35466a1-cfd6-450a-b35e-683fcdf30363` | manage | Grants the required permissions to Azure Batch Resource Provider to manage compute and other backing resources in the subscription. |
| Azure Migrate Execute Expert | `1cfa4eac-9a23-481c-a793-bfb6958e836b` | manage, assigns roles | Grants restricted access on an Azure Migrate project to only perform migration related operations, including replication, execution of test migrations, tracking and monitoring of migration progress, and initiation of agentless and agent-based migrations. |
| Azure Red Hat OpenShift Disk Storage Operator | `5b7237c5-45e1-49d6-bc18-a1f62f400748` | manage | Install Container Storage Interface (CSI) drivers that enable your cluster to use Azure Disks. Set OpenShift cluster-wide storage defaults to ensure a default storageclass exists for clusters. |
| Azure Red Hat OpenShift Hosted Control Planes Cluster API Provider | `88366f10-ed47-4cc0-9fab-c8a06148393e` | manage | Enables permissions to allow cluster API to manage nodes, networks and disks for OpenShift cluster. |
| Compute Diagnostics Role | `df2711a6-406d-41cf-b366-b0250bff9ad1` | manage | Grants permissions to execute diagnostics provided by Compute Diagnostic Service for Compute Resources. |
| Compute Gallery Artifacts Publisher | `85a2d0d9-2eba-4c9c-b355-11c2cc0788ab` | manage | This is the role for publishing gallery artifacts. |
| Compute Gallery Image Reader | `cf7c76d2-98a3-4358-a134-615aa78bf44d` | read | This is the role for reading gallery images. |
| Compute Gallery Sharing Admin | `1ef6a3be-d0ac-425d-8c01-acb62866290b` | manage | This role allows user to share gallery to another subscription/tenant or share it to the public. |
| Compute Recommendations Role | `e82342c9-ac7f-422b-af64-e426d2e12b2d` | manage | Grants permissions to call Compute Recommendations APIs provided by Compute Diagnostic Resource Provider service. |
| Data Operator for Managed Disks | `959f8984-c045-4866-89c7-12bf9737be2e` | data | Provides permissions to upload data to empty managed disks, read, or export data of managed disks (not attached to running VMs) and snapshots using SAS URIs and Azure AD authentication. |
| Dedicated Host Contributor Role | `96ebd254-ecc7-4590-aff5-e9af3ff5f3b3` | manage | This is the role created for DedicatedHosts Contributor |
| Defender Agentless VM Scan | `d24ecba3-c1f4-40fa-a7bb-4588a071e8fd` | manage | Role that provides access to disk snapshot for security analysis. |
| Defender Servers P1 | `78b19ac9-582c-44d8-9e11-733ae424ad83` | manage | Defender Servers P1 |
| Defender SQL Servers On Machines | `d9468a2b-1820-47e1-a40e-d2b7fba1879a` | manage | Microsoft Defender for SQL Servers On Machines role. Grant permissions for enablement. |
| Desktop Virtualization Virtual Machine Contributor | `a959dbd1-f747-45e3-8ba6-dd80f235f97c` | manage | This role is in preview and subject to change. Provide permission to the Azure Virtual Desktop Resource Provider to create, delete, update, start, and stop virtual machines. |
| Diagnostics Operator | `64375caa-ac3e-48b3-9492-da4d60aba7bb` | manage | Collect diagnostic information regarding Virtual Machine and Virtual Machine Scale Sets |
| Disk Backup Reader | `3e5e47e6-65f7-47ef-90b5-e5dd4d455f24` | manage | Provides permission to backup vault to perform disk backup. |
| Disk Encryption Set Operator for Managed Disks | `136d308c-0937-4a49-9bd7-edfb42adbffc` | manage | Provides permissions to read, write or delete disk encryption sets which are used for encrypting managed disks with customer managed keys |
| Disk Pool Operator | `60fc6e62-5479-42d4-8bf4-67625fcc2840` | manage | Used by the StoragePool Resource Provider to manage Disks added to a Disk Pool. |
| Disk Restore Operator | `b50d9833-a0cb-478e-945f-707fcc997c13` | manage | Provides permission to backup vault to perform disk restore. |
| Disk Snapshot Contributor | `7efff54f-a5b4-42b5-a1c5-5411624893ce` | manage | Provides permission to backup vault to manage disk snapshots. |
| Elastic SAN Snapshot Exporter | `1c4770c0-34f7-4110-a1ea-a5855cc7a939` | manage | Allows for creating and exporting Snapshot of Elastic San Volume |
| Elastic SAN Volume Importer | `90e8b822-3e73-47b5-868a-787dc80c008f` | manage | Allows for Importing Elastic San Volume |
| Scheduled Events Contributor | `b67fe603-310e-4889-b9ee-8257d09d353d` | manage | Provides access to scheduled event actions |
| SSH PublicKeys Contributor Role | `fc6e3395-6a8c-4527-bb4c-d0abd41e8e74` | manage | This is the role created for SSH PublicKeys Contributor |
| SSH PublicKeys Reader Role | `31ef6312-5b0c-4ce9-8c5d-587a91344fe7` | read | This is the role created for SSH PublicKeys Reader |
| Windows Admin Center Administrator Login | `a6333a3e-0164-44c3-b281-7a577aff287f` | manage + data | Let's you manage the OS of your resource via Windows Admin Center as an administrator. |

### Microsoft.ComputeLimit (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Compute Limit Operator | `980cf6f7-edec-4fd1-8e9e-28f70b1d5258` | manage | Read and manage compute limits using compute limit operations. |

### Microsoft.ComputeSchedule (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Auto Actions Contributor | `a8d01690-9418-4783-8ca2-9f0f1791783d` | manage | Allows users to manage Auto Actions resources. |
| Desktop Virtualization Power On Off Contributor | `40c5ff49-9181-41f8-ae61-143b0e78555e` | manage | Provide permission to the Azure Virtual Desktop Resource Provider to start and stop virtual machines. |
| Recurring Scheduled Actions Contributor | `376d0802-aca8-4c2d-83a5-c88630f396fe` | manage | Allows users to use Recurring Scheduled Actions offered by Microsoft.ComputeSchedule |
| Scheduled Actions Contributor | `6fbca9a8-3561-41fd-8b20-6576043c1076` | manage | Allows users to use Scheduled Actions offered by Microsoft.ComputeSchedule |

### Microsoft.ConfidentialLedger (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Confidential Ledger Contributor | `9cf8853f-1e61-4999-915d-3e018bfc8a71` | manage | Allows full management of Confidential Ledger resources, including create, read, update, delete, backup and private endpoint connection management. |
| Confidential Ledger Data Contributor | `f1641a58-a144-402b-baf9-39d1a4c10119` | data | Allows read and write access to Confidential Ledger transactions, including reading entries, receipts, and transaction status, and creating new ledger entries. |
| Confidential Ledger Data Reader | `4f1e6fca-3fde-4291-961e-642def6d5e1d` | data | Allows read access to Confidential Ledger transactions, including reading entries, receipts, and transaction status. |

### Microsoft.Confluent (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft Confluent Contributor role | `5052f0f9-7e27-4570-bc13-9ee1cf442526` | manage | Microsoft Confluent Provider role to manage organizations and child resource. |

### Microsoft.ConnectedVMwarevSphere (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Arc VMware Private Cloud User | `ce551c02-7c42-47e0-9deb-e3b6fc3a9a83` | manage | Azure Arc VMware Private Cloud User has permissions to use the VMware cloud resources to deploy VMs. |

### Microsoft.Consumption (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Reservation Purchaser | `f7b75c60-3036-4b75-91c3-6b41c27c1689` | manage | Lets you purchase reservations |

### Microsoft.ContainerInstance (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Container Instances Contributor Role | `5d977122-f97e-4b4d-a52f-6b43003ddb4d` | manage | Grants read/write access to container groups provided by Azure Container Instances |

### Microsoft.ContainerRegistry (23)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| AcrDelete | `c2f4ef07-c644-48eb-af81-4b1b4947fb11` | manage | acr delete |
| AcrImageSigner | `6cef56e8-d556-48e5-a04f-b8e64114680f` | manage + data | Planned DEPRECATION on March 31, 2028. Grant the signing permission for content trust. As content trust is being deprecated and will be completely removed on March 31, 2028, this role will also be removed. Refer to https://aka.ms/acr/dctdeprecation for details and transition guidance. |
| AcrPull | `7f951dda-4ed3-4680-a7ca-43fe172d538d` | read | acr pull |
| AcrPush | `8311e382-0749-4cb8-b61a-304f252e45ec` | manage | acr push |
| AcrQuarantineReader | `cdda3590-29a3-44f6-95f2-9f980659eb04` | data | acr quarantine data reader |
| AcrQuarantineWriter | `c8d4ff99-41c3-41a8-9f60-21dfdad59608` | manage + data | acr quarantine data writer |
| Container Registry Cache Rule Administrator | `df87f177-bb12-4db1-9793-a413691eff94` | manage | Create, Read, Update, and Delete Cache Rules in Container Registry. This role doesn't grant permissions to manage Credential Sets. |
| Container Registry Cache Rule Reader | `c357b964-0002-4b64-a50d-7a28f02edc52` | read | Read the configuration of Cache Rules in Container Registry. This permission doesn't grant permission to read Credential Sets. |
| Container Registry Configuration Reader and Data Access Configuration Reader | `69b07be0-09bf-439a-b9a6-e73de851bd59` | manage | Provides permissions to list container registries and registry configuration properties. Provides permissions to list data access configuration such as admin user credentials, scope maps, and tokens, which can be used to read, write or delete repositories and images. Does not provide direct permissions to read, list, or write registry contents including repositories and images. Does not provide permissions to modify data plane content such as imports, Artifact Cache or Sync, and Transfer Pipelines. Does not provide permissions for managing Tasks. |
| Container Registry Connected Registry Administrator | `281928aa-9782-4d9a-954a-3f34c1ed9f95` | manage | Can manage connected registries in a container registry, including the scope maps and tokens required to provision and operate them. |
| Container Registry Connected Registry Reader | `93f83a62-9a8b-4821-9827-5b3ee513aec3` | read | Can view connected registries and their associated scope maps and tokens in a container registry. |
| Container Registry Contributor and Data Access Configuration Administrator | `3bc748fc-213d-45c1-8d91-9da5725539b9` | manage | Provides permissions to create, list, and update container registries and registry configuration properties. Provides permissions to configure data access such as admin user credentials, scope maps, and tokens, which can be used to read, write or delete repositories and images. Does not provide direct permissions to read, list, or write registry contents including repositories and images. Does not provide permissions to modify data plane content such as imports, Artifact Cache or Sync, and Transfer Pipelines. Does not provide permissions for managing Tasks. |
| Container Registry Credential Set Administrator | `f094fb07-0703-4400-ad6a-e16dd8000e14` | manage | Create, Read, Update, and Delete Credential Sets in Container Registry. This role doesn't affect the needed permissions for storing content inside Azure Key Vault. This role also doesn't grant permissions to manage Cache Rules. |
| Container Registry Credential Set Reader | `29093635-9924-4f2c-913b-650a12949526` | read | Read the configuration of Credential Sets in Container Registry. This permission doesn't allow permission to see content inside Azure Key vault only the content inside Container Registry. This permission doesn't grant permission to read Cache Rules. |
| Container Registry Data Importer and Data Reader | `577a9874-89fd-4f24-9dbd-b5034d0ad23a` | manage + data | Provides the ability to import images into a registry through the registry import operation. Provides the ability to list repositories, view images and tags, get manifests, and pull images. Does not provide permissions for importing images through configuring registry transfer pipelines such as import and export pipelines. Does not provide permissions for importing through configuring Artifact Cache or Sync rules. |
| Container Registry Repository Catalog Lister | `bfdb9389-c9a5-478a-bb2f-ba9ca092c3c7` | data | Allows for listing all repositories in an Azure Container Registry. |
| Container Registry Repository Contributor | `2efddaa5-3f1f-4df3-97df-af3f13818f4c` | data | Allows for read, write, and delete access to Azure Container Registry repositories, but excluding catalog listing. |
| Container Registry Repository Reader | `b93aa761-3e63-49ed-ac28-beffa264f7ac` | data | Allows for read access to Azure Container Registry repositories, but excluding catalog listing. |
| Container Registry Repository Writer | `2a1e307c-b015-4ebd-883e-5b7698a07328` | data | Allows for read and write access to Azure Container Registry repositories, but excluding catalog listing. |
| Container Registry Tasks Contributor | `fb382eab-e894-4461-af04-94435c366c3f` | manage | Provides permissions to configure, read, list, trigger, or cancel Container Registry Tasks, Task Runs, Task Logs, Quick Runs, Quick Builds, and Task Agent Pools. Permissions granted for Tasks management can be used for full registry data plane permissions including reading/writing/deleting container images in registries. Permissions granted for Tasks management can also be used to run customer authored build directives and run scripts to build software artifacts. |
| Container Registry Transfer Pipeline Contributor | `bf94e731-3a51-4a7c-8c54-a1ab9971dfc1` | manage | Provides the ability to transfer, import, and export artifacts through configuring registry transfer pipelines that involve intermediary storage accounts and key vaults. Does not provide permissions to push or pull images. Does not provide permissions to create, manage, or list storage accounts or key vaults. Does not provide permissions to perform role assignments. |
| Defender For Container Registries Operator | `c5c82243-e78e-43f9-8428-793bba85b28e` | data | Grants Microsoft Defender for Cloud access to Azure Container Registries |
| Defender Registry Access | `96062cf7-95ca-4f89-9b9d-2a2aa47356af` | manage + data | Grants Microsoft Defender for Cloud access to Azure Container Registry for security assessment of container images |

### Microsoft.ContainerService (36)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure AI Manager and Namespace RBAC Inference Operator | `82b2f1a9-9593-4498-a824-c209343a28ec` | data | Allows read access to all objects in an Azure AI Manager namespace, plus the ability to read Secrets and invoke inference against AI models deployed in that namespace. This role does not allow modifying objects, roles, or role bindings. However, the ability to read Secrets allows the holder to obtain ServiceAccount tokens in the namespace. Applying this role at the AI Manager scope will give access across all namespaces. |
| Azure AIManager and namespace RBAC Reader | `9c77f8a7-b0b9-4462-844c-de6e66add8ba` | data | Allows read-only access to all objects in an Azure AI Manager namespace, except Secrets, roles, and role bindings. Applying this role at the AI Manager scope will give access across all namespaces. |
| Azure AIManager Contributor | `413f2675-4911-4010-be3b-c720b43a3c59` | manage | Grants read/write access to Azure resources provided by Kubernetes AI Manager, including aimanagers, deployments, namespace, etc. |
| Azure AIManager User | `223653d0-bf85-419e-ac7a-a67edf5fc44b` | manage | Grants read access to Azure resources provided by Kubernetes AI Manager, including aimanagers, deployments, namespace, etc. |
| Azure Kubernetes Fleet Manager ABAC Custom Resources Reader | `20cf746c-c765-402a-885e-c389c64478ce` | manage + data | Allows read-only access to view Kubernetes custom resources on Azure Kubernetes Fleet Manager fleets. This role enables viewing custom resources without the ability to create, modify, or delete them. Applying this role at cluster scope will give read access to custom resources across all namespaces. More information on supported attributes for Attribute-Based Access Control (ABAC) conditions can be found under documentation at aka.ms/aks/abac/custom-resources/docs |
| Azure Kubernetes Fleet Manager ABAC Custom Resources Reader for Member Clusters | `e1663658-d5f7-4383-9afb-af9fdc9c5eae` | data | Allows read-only access to view Kubernetes custom resources on Azure Kubernetes Fleet Manager member clusters. This role enables viewing custom resources without the ability to create, modify, or delete them. Applying this role at cluster scope will give read access to custom resources across all namespaces. More information on supported attributes for Attribute-Based Access Control (ABAC) conditions can be found under documentation at aka.ms/aks/abac/custom-resources/docs |
| Azure Kubernetes Fleet Manager ABAC Custom Resources Writer | `ff8eb232-5069-437e-94e5-31112ef30539` | manage + data | Allows write and delete access to manage Kubernetes custom resources on Azure Kubernetes Fleet Manager fleets. This role enables creating, modifying, and deleting custom resources. Applying this role at cluster scope will give access to custom resources across all namespaces. More information on supported attributes for Attribute-Based Access Control (ABAC) conditions can be found under documentation at aka.ms/aks/abac/custom-resources/docs |
| Azure Kubernetes Fleet Manager ABAC Custom Resources Writer for Member Clusters | `673366d4-9664-4020-b03b-b0093366bff9` | data | Allows write and delete access to manage Kubernetes custom resources on Azure Kubernetes Fleet Manager member clusters. This role enables creating, modifying, and deleting custom resources. Applying this role at cluster scope will give access to custom resources across all namespaces. More information on supported attributes for Attribute-Based Access Control (ABAC) conditions can be found under documentation at aka.ms/aks/abac/custom-resources/docs |
| Azure Kubernetes Fleet Manager Contributor Role | `63bb64ad-9799-4770-b5c3-24ed299a07bf` | manage | Grants read/write access to Azure resources provided by Azure Kubernetes Fleet Manager, including fleets, fleet members, fleet update strategies, fleet update runs, etc. |
| Azure Kubernetes Fleet Manager Hub Cluster User Role | `850c5848-fc51-4a9a-8823-f220370626e3` | manage | Grants read access to Azure Kubernetes Fleet Manager as well as the Kubernetes config file to connect to the fleet-managed hub cluster. |
| Azure Kubernetes Fleet Manager RBAC Admin | `434fb43a-c01c-447e-9f67-c3ad923cfaba` | manage + data | Grants read/write access to Kubernetes resources within a namespace in the fleet-managed hub cluster - provides write permissions on most objects within a a namespace, with the exception of ResourceQuota object and the namespace object itself. Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Fleet Manager RBAC Admin for Member Clusters | `d1f699ed-700a-4c77-a22f-29890ac7b115` | data | This role grants admin access - provides write permissions on most objects within a namespace, with the exception of ResourceQuota object and the namespace object itself. Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Fleet Manager RBAC Cluster Admin | `18ab4d3d-a1bf-4477-8ad9-8359bc988f69` | manage + data | Grants read/write access to all Kubernetes resources in the fleet-managed hub cluster. |
| Azure Kubernetes Fleet Manager RBAC Cluster Admin for Member Clusters | `79a36d98-eb96-4a76-ae1d-481dc98d2c23` | data | Lets you manage all resources in the member clusters in the fleet. |
| Azure Kubernetes Fleet Manager RBAC Cluster Reader | `bd80684d-2f5f-4130-892a-0955546282de` | manage + data | Grants read-only access to most Kubernetes cluster-scoped resources in the fleet-managed hub cluster. |
| Azure Kubernetes Fleet Manager RBAC Cluster Writer | `1dc4cd5a-de51-4ee4-bc8e-b40e9c17e320` | manage + data | Grants read/write access to most Kubernetes cluster-scoped resources in the fleet-managed hub cluster. |
| Azure Kubernetes Fleet Manager RBAC Reader | `30b27cfc-9c84-438e-b0ce-70e35255df80` | manage + data | Grants read-only access to most Kubernetes resources within a namespace in the fleet-managed hub cluster. It does not allow viewing roles or role bindings. This role does not allow viewing Secrets, since reading the contents of Secrets enables access to ServiceAccount credentials in the namespace, which would allow API access as any ServiceAccount in the namespace (a form of privilege escalation).  Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Fleet Manager RBAC Reader for Member Clusters | `463ad26c-fcce-4469-9c7f-5653d8acbab5` | data | Allows read-only access to see most objects in a namespace. It does not allow viewing roles or role bindings. This role does not allow viewing Secrets, since reading the contents of Secrets enables access to ServiceAccount credentials in the namespace, which would allow API access as any ServiceAccount in the namespace (a form of privilege escalation).  Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Fleet Manager RBAC Writer | `5af6afb3-c06c-4fa4-8848-71a8aee05683` | manage + data | Grants read/write access to most Kubernetes resources within a namespace in the fleet-managed hub cluster. This role does not allow viewing or modifying roles or role bindings. However, this role allows accessing Secrets as any ServiceAccount in the namespace, so it can be used to gain the API access levels of any ServiceAccount in the namespace.  Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Fleet Manager RBAC Writer for Member Clusters | `50346970-0998-40f2-b47d-f3b8809840f8` | data | Allows read/write access to most objects in a namespace. This role does not allow viewing or modifying roles or role bindings. However, this role allows accessing Secrets and running Pods as any ServiceAccount in the namespace, so it can be used to gain the API access levels of any ServiceAccount in the namespace.  Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Service Agent Pool Manager Role | `1b7f3653-4324-473a-9165-bc55e4d04ba8` | manage | Role for agentpool related actions |
| Azure Kubernetes Service Cluster Admin Role | `0ab0b1a8-8aac-4efd-b8c2-3ee1fb270be8` | manage | List cluster admin credential action. |
| Azure Kubernetes Service Cluster Monitoring User | `1afdec4b-e479-420e-99e7-f82237c7c5e6` | manage | List cluster monitoring user credential action. |
| Azure Kubernetes Service Cluster User Role | `4abbcc35-e782-43d8-92c5-2d3f1bd2253f` | manage | List cluster user credential action. |
| Azure Kubernetes Service Contributor Role | `ed7f3fbd-7b88-4dd4-9017-9adb7ce333f8` | manage | Grants access to read and write Azure Kubernetes Service clusters |
| Azure Kubernetes Service Machine Manager Role | `8e253927-1f29-4d89-baa2-c3a549eff423` | manage | Role for machine related actions |
| Azure Kubernetes Service Namespace Contributor | `289d8817-ee69-43f1-a0af-43a45505b488` | manage | Allows users to create and manage Azure Kubernetes Service namespace resources. |
| Azure Kubernetes Service Namespace User | `c9f76ca8-b262-4b10-8ed2-09cf0948aa35` | manage | Allows users to read Azure Kubernetes Service namespace resources. In-cluster namespace access further requires assignment of Azure Kubernetes Service RBAC roles to the namespace resource for an Entra ID enabled cluster. |
| Azure Kubernetes Service Prepared Image Specification Contributor | `4f772c11-8026-4833-859c-5c23e84b5c30` | manage | Allows users to create and manage Prepared Image Specification resources. |
| Azure Kubernetes Service Prepared Image Specification Reader | `ed915fdf-c373-4707-988e-fb5d15a5a9ec` | read | Allows read-only access to Prepared Image Specification resources. |
| Azure Kubernetes Service RBAC Admin | `3498e952-d568-435e-9b2c-8d77e338d7f7` | manage + data | Lets you manage all resources under cluster/namespace, except update or delete resource quotas and namespaces. |
| Azure Kubernetes Service RBAC Cluster Admin | `b1ff04bb-8a4e-4dc4-8eb5-8693973ce19b` | manage + data | Lets you manage all resources in the cluster. |
| Azure Kubernetes Service RBAC Reader | `7f6c6a51-bcf8-42ba-9220-52d62157d7db` | data | Allows read-only access to see most objects in a namespace. It does not allow viewing roles or role bindings. This role does not allow viewing Secrets, since reading the contents of Secrets enables access to ServiceAccount credentials in the namespace, which would allow API access as any ServiceAccount in the namespace (a form of privilege escalation). Applying this role at cluster scope will give access across all namespaces. |
| Azure Kubernetes Service RBAC Writer | `a7ffa36f-339b-4b5c-8bdf-e2c188b2c0eb` | data | Allows read/write access to most objects in a namespace.This role does not allow viewing or modifying roles or role bindings. However, this role allows accessing Secrets and running Pods as any ServiceAccount in the namespace, so it can be used to gain the API access levels of any ServiceAccount in the namespace. Applying this role at cluster scope will give access across all namespaces. |
| Defender Containers Sensor | `5e93ba01-8f92-4c7a-b12a-801e3df23824` | manage | Grants Microsoft Defender for Cloud access to Azure Kubernetes Services |
| Defender Kubernetes API Access | `d5a2ae44-610b-4500-93be-660a0c5f5ca6` | manage | Grants Microsoft Defender for Cloud access to Azure Kubernetes Services |

### Microsoft.CustomerLockbox (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Customer Lockbox Approver for Subscription | `4dae6930-7baf-46f5-909e-0383bc931c46` | manage | Can approve Microsoft support requests to access specific resources contained within a subscription, or the subscription itself, when Customer Lockbox for Microsoft Azure is enabled on the tenant where the subscription resides. |

### Microsoft.D365CustomerInsights (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Dynamics 365 Customer Insights Service Role | `89f7a3ec-e9d0-40eb-9b96-c016a5c2a53f` | manage | Enables Diagnostic Logging setup for Customer Insights instances. |

### Microsoft.Dashboard (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Managed Grafana Workspace Contributor | `5c2d7e57-b7c2-4d8a-be4f-82afa42c6e95` | manage | Can manage Azure Managed Grafana resources, without providing access to the workspaces themselves. |
| Azure Monitor Dashboards with Grafana Contributor | `0618ae3d-2930-4bb7-aa00-718db34ee9f9` | manage | Can manage dashboards with Grafana. |
| Grafana Admin | `22926164-76b3-42b3-bc55-97df8dab3e41` | data | Manage server-wide settings and manage access to resources such as organizations, users, and licenses. |
| Grafana Editor | `a79a5197-3a5c-4973-a920-486035ffd60f` | data | Create, edit, delete, or view dashboards; create, edit, or delete folders; and edit or view playlists. |
| Grafana Limited Viewer | `41e04612-9dac-4699-a02b-c82ff2cc3fb5` | data | View home page. |
| Grafana Viewer | `60921a7e-fef1-4a43-9b16-a26c52ad4769` | data | View dashboards, playlists, and query data sources. |

### Microsoft.Databox (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Data Box Contributor | `add466c9-e687-43fc-8d98-dfcf8d720be5` | manage | Lets you manage everything under Data Box Service except giving access to others. |
| Data Box Reader | `028f4ed7-e2a9-465e-a8f4-9c0ffdfdc027` | manage | Lets you manage Data Box Service except creating order or editing order details and giving access to others. |

### Microsoft.DataBoxEdge (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Stack Edge Operations Role | `12b8206a-0216-4469-908d-a3e2025fe085` | manage | Built in role for managing operations in azure stack edge |

### Microsoft.Databricks (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Defender Databricks Operator | `0e2ecf2a-0574-4b08-89e2-be133aa6303f` | manage | Grants permissions for Microsoft Defender for Cloud feature on Databricks. |

### Microsoft.Datadog (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr Datadog Contributor | `81b67e46-ef5b-4404-bddd-090985bb4a28` | manage | Provides access to Datadog Control Plane Operations |

### Microsoft.DataFactory (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Data Factory Contributor | `673868aa-7521-48a0-acc6-0f60742d39f5` | manage | Create and manage data factories, as well as child resources within them. |

### Microsoft.DataMigration (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| SqlDb Migration Role | `189207d4-bb67-4208-a635-b06afe8b2c57` | manage | Role for SqlDb migration |
| SqlMI Migration Role | `1d335eef-eee1-47fe-a9e0-53214eba8872` | manage | Role for SqlMI migration |
| SqlVM Migration Role | `ae8036db-e102-405b-a1b9-bae082ea436d` | manage | Role for SqlVM migration |

### Microsoft.DataProtection (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Backup Contributor | `5e467623-bb1f-42f4-a55d-6e525e11384b` | manage | Lets you manage backups, but can't delete vaults and give access to others |
| Backup MUA Admin | `c2a970b4-16a7-4a51-8c84-8a8ea6ee0bb8` | manage | Backup MultiUser-Authorization. Can create/delete ResourceGuard |
| Backup MUA Operator | `f54b6d04-23c6-443e-b462-9c16ab7b4a52` | manage | Backup MultiUser-Authorization. Allows user to perform critical operation protected by resourceguard |

### Microsoft.DBforMySQL (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Defender Open Source Relational Databases | `99626c15-0799-47ad-96ab-f298031f69d6` | manage | Microsoft Defender for Open Source Relational Databases role. Grant permissions for enablement. |
| MySQL Backup And Export Operator | `d18ad5f3-1baf-4119-b49b-d944edb1f9d0` | manage | Grants full access to manage backup and export resources |

### Microsoft.DBforPostgreSQL (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| PostgreSQL Flexible Server Long Term Retention Backup Role | `c088a766-074b-43ba-90d4-1fb21feae531` | manage | Role to allow backup vault to access PostgreSQL Flexible Server Resource APIs for Long Term Retention Backup. |

### Microsoft.DesktopVirtualization (13)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Application Group Contributor | `ca6382a4-1721-4bcf-a114-ff0c70227b6b` | manage | Contributor of the Application Group. |
| Desktop Virtualization App Attach Contributor | `97dfb3ce-e936-462c-9425-9cdb67e66d45` | manage | Provide permission to manage app attach resources |
| Desktop Virtualization Application Group Contributor | `86240b0e-9422-4c43-887b-b61143f32ba8` | manage | Contributor of the Desktop Virtualization Application Group. |
| Desktop Virtualization Application Group Reader | `aebf23d0-b568-4e86-b8f9-fe83a2c6ab55` | manage | Reader of the Desktop Virtualization Application Group. |
| Desktop Virtualization Contributor | `082f0a83-3be5-4ba1-904c-961cca79b387` | manage | Contributor of Desktop Virtualization. |
| Desktop Virtualization Host Pool Contributor | `e307426c-f9b6-4e81-87de-d99efb3c32bc` | manage | Contributor of the Desktop Virtualization Host Pool. |
| Desktop Virtualization Host Pool Reader | `ceadfde2-b300-400a-ab7b-6143895aa822` | manage | Reader of the Desktop Virtualization Host Pool. |
| Desktop Virtualization Reader | `49a72310-ab8d-41df-bbb0-79b649203868` | manage | Reader of Desktop Virtualization. |
| Desktop Virtualization Session Host Operator | `2ad6aaab-ead9-4eaa-8ac5-da422f562408` | manage | Operator of the Desktop Virtualization Session Host. |
| Desktop Virtualization User | `1d18fff3-a72a-46b5-b4a9-0b38a3cd7e63` | data | Allows user to use the applications in an application group. |
| Desktop Virtualization User Session Operator | `ea4bfff8-7fb4-485a-aadd-d4129a0ffaa6` | manage | Operator of the Desktop Virtualization User Session. |
| Desktop Virtualization Workspace Contributor | `21efdde3-836f-432b-bf3d-3e8e734d4b2b` | manage | Contributor of the Desktop Virtualization Workspace. |
| Desktop Virtualization Workspace Reader | `0fa44ee9-7a7d-466b-9bb2-2bf446b1204d` | manage | Reader of the Desktop Virtualization Workspace. |

### Microsoft.DevCenter (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Deployment Environments Reader | `eb960402-bf75-4cc3-8d68-35b34f960f72` | data | Provides read access to environment resources. |
| Deployment Environments User | `18e40d4e-8d2e-438d-97e1-9528336e149c` | data | Provides access to manage environment resources. |
| DevCenter Dev Box User | `45d50f46-0b78-4001-a660-4198cbe8cd05` | data | Provides access to create and manage dev boxes. |
| DevCenter Owner | `4c6569b6-f23e-4295-9b90-bd4cc4ff3292` | manage, assigns roles | Provides access to manage all Microsoft.DevCenter resources, and to manage access to Microsoft.DevCenter resources by adding or removing role assignments for the DevCenter Project Admin and DevCenter Dev Box roles. |
| DevCenter Project Admin | `331c37c6-af14-46d9-b9f4-e1909e1b95a0` | manage + data | Provides access to manage project resources. |

### Microsoft.DeviceOnboarding (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Device Onboarding Contributor | `a954a0e0-f57f-4606-8421-fd7bd4e54b0f` | manage | Can read, write, or delete resources for onboarding services, policies, and device states. |
| Azure Device Onboarding Discovery Contributor | `a227fb39-f479-404b-96fd-0176f5d88ab4` | manage | Can read, write or delete the discovery and it's child resources. |

### Microsoft.DeviceRegistry (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Device Registry Administrator | `12675fd7-7f59-493f-9201-f7944860a2f1` | manage | Azure Device Registry Administrator |
| Azure Device Registry Contributor | `a5c3590a-3a1a-4cd4-9648-ea0a32b15137` | manage + data | Allows for full access to IoT devices within Azure Device Registry Namespace. |
| Azure Device Registry Credentials Contributor | `09267e11-2e06-40b5-8fe4-68cea20794c9` | manage | Allows for full access to manage credentials and policies within Azure Device Registry Namespace. |
| Azure Device Registry Onboarding | `547f7f0a-69c0-4807-bd9e-0321dfb66a84` | manage + data | Allows for full access to Azure Device Registry Namespace and X.509 certificate provisioning. |
| Azure IoT Operations Administrator | `5bc02df6-6cd5-43fe-ad3d-4c93cf56cc16` | manage | View, create, edit and delete AIO resources. Manage all resources, including instance and its downstream resources. |
| Azure IoT Operations Onboarding | `7b7c71ed-33fa-4ed2-a91a-e56d5da260b5` | manage, assigns roles | User can Azure arc connect and deploy Azure IoT Operations securely. |

### Microsoft.Devices (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Device Provisioning Service Data Contributor | `dfce44e4-17b7-4bd1-a6d1-04996ec95633` | data | Allows for full access to Device Provisioning Service data-plane operations. |
| Device Provisioning Service Data Reader | `10745317-c249-44a1-a5ce-3a4353c0bbd8` | data | Allows for full read access to Device Provisioning Service data-plane properties. |
| IoT Hub Data Contributor | `4fc6c259-987e-4a07-842e-c321cc9d413f` | data | Allows for full access to IoT Hub data plane operations. |
| IoT Hub Data Reader | `b447c946-2db7-41ec-983d-d8bf3b1c77e3` | data | Allows for full read access to IoT Hub data-plane properties |
| IoT Hub Registry Contributor | `4ea46cd5-c1b2-4a8e-910b-273211f9ce47` | data | Allows for full access to IoT Hub device registry. |
| IoT Hub Twin Contributor | `494bdba2-168f-4f31-a0a1-191d2f7c028c` | data | Allows for read and write access to all IoT Hub device and module twins. |

### Microsoft.DeviceUpdate (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Device Update Agent | `2a740172-0fc2-4039-972c-b31864cd47d6` | data | Provide full access to all Azure Device Update agent operations |
| Device Update Administrator | `02ca0879-e8e4-47a5-a61e-5c618b76e64a` | manage + data | Gives you full access to management and content operations |
| Device Update Content Administrator | `0378884a-3af5-44ab-8323-f5b22f9f3c98` | manage + data | Gives you full access to content operations |
| Device Update Content Reader | `d1ee9a80-8b14-47f0-bdc2-f4a351625a7b` | manage + data | Gives you read access to content operations, but does not allow making changes |
| Device Update Contributor | `f82fbe13-0f98-4809-af81-b82c343db82f` | manage | Gives you full access to manage Device Update accounts, instances, and private endpoint connections |
| Device Update Deployments Administrator | `e4237640-0e3d-4a46-8fda-70bc94856432` | manage + data | Gives you full access to management operations |
| Device Update Deployments Reader | `49e2f5d2-7741-4835-8efa-19e1fe35e47f` | manage + data | Gives you read access to management operations, but does not allow making changes |
| Device Update Reader | `e9dba6fb-3d52-4cf0-bce3-f06ce71b9e0f` | manage + data | Gives you read access to management and content operations, but does not allow making changes |

### Microsoft.DevOpsInfrastructure (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| DevOps Infrastructure Contributor | `76153a9e-0edb-49bc-8e01-93c47e6b5180` | manage | Read, write, delete and perform actions on Managed DevOps Pools |

### Microsoft.DevTestLab (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| DevTest Labs User | `76283e04-6283-4c54-8f91-bcf1374a3c64` | manage | Lets you connect, start, restart, and shutdown your virtual machines in your Azure DevTest Labs. |

### Microsoft.DigitalTwins (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Digital Twins Data Owner | `bcd981a7-7f74-457b-83e1-cceb9e632ffe` | data | Full access role for Digital Twins data-plane |
| Azure Digital Twins Data Reader | `d57506d4-4c8d-48b1-8587-93c323f6a5a3` | data | Read-only role for Digital Twins data-plane properties |

### Microsoft.Discovery (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft Discovery Bookshelf Index Data Reader - Preview | `8ec773c5-7ce6-4b78-91d1-182f8faa536d` | data | Grants query access to search and retrieve data from Microsoft Discovery Bookshelf knowledge bases. This is the minimum role required to use the retrieve action when linking a knowledge base to an agent. This role is in preview and subject to change. |
| Microsoft Discovery Chat Model Reader - Preview | `5e523d62-66de-4912-99be-6b009b7839cc` | read | Read-only access to Discovery chat model deployments: allows listing chat model deployments and reading their details. Does not allow creating, modifying, or deleting deployments. Intended to be assigned alongside Discovery project roles so users can view and select the models available to them (e.g. in the agent-create model picker). This role is in preview and subject to change. |
| Microsoft Discovery Platform Administrator (Preview) | `7a2b6e6c-472e-4b39-8878-a26eb63d75c6` | manage + data, assigns roles | Grants full access to manage Microsoft.Discovery resources. This role is in preview and subject to change. |
| Microsoft Discovery Platform Contributor (Preview) | `01288891-85ee-45a7-b367-9db3b752fc65` | manage + data | Grants permissions to view and operate on most Discovery platform resources, including workspaces, supercomputers, storages, agents, bookshelves, data containers, models, tools, workflows, and investigations, as well as perform data plane actions, but does not allow creating, updating, or deleting core resources such as workspaces, supercomputers, storages, bookshelves, node pools, or projects. This role is in preview and subject to change. |
| Microsoft Discovery Platform Reader (Preview) | `3bb7c424-af4e-436b-bfcc-8779c8934c31` | data | Grants readonly permissions to view Microsoft.Discovery resources. This role in preview and subject to change. |
| Microsoft Discovery Project Contributor - Preview | `c883607b-5c40-4930-b09a-19f58ae1c538` | manage + data | Full operational control over an existing Discovery project: investigations and conversations (read/write/delete) plus project settings update and deletion. Does not allow creating new projects, assigning roles, or managing tools or knowledge bases. This role is in preview and subject to change. |
| Microsoft Discovery Project Reader - Preview | `ac7d1e6d-3070-4d7d-9cd9-7adbf5cdd579` | data | Read-only access to an existing Discovery project and its contents, including its investigations and conversations. Does not allow creating, modifying, or deleting any resources, nor assigning roles. This role is in preview and subject to change. |
| Microsoft Discovery Tools Reader - Preview | `84c36cf8-7fcd-4453-af30-5f5b52b86732` | read | Read-only access to Discovery tool definitions: allows listing tools and reading their definitions. Does not allow creating, modifying, deleting, or running tools. Intended to be assigned alongside Discovery project roles so users can view the tools available to them. This role is in preview and subject to change. |

### Microsoft.DocumentDB (15)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Cosmos DB Account Reader Role | `fbdf93bf-df7d-467e-a4d2-9458aa1360c8` | manage | Can read Azure Cosmos DB Accounts data |
| Cosmos DB Long Term Retention Backup Role | `fc896ebc-f9a8-484d-a5ff-bd6a8c36289f` | manage | Allows performing long term retention backup operations for Cosmos DB |
| Cosmos DB Long Term Retention Restore Role | `955d0cb2-de4e-43ed-819a-14220e079ba7` | manage | Allows performing long term retention restore operations for Cosmos DB |
| Cosmos DB Operator | `230815da-be43-4aae-9cb4-875f7bd000aa` | manage | Lets you manage Azure Cosmos DB accounts, but not access data in them. Prevents access to account keys and connection strings. |
| CosmosBackupOperator | `db7b14f2-5adf-42da-9f96-f2ee17bab5cb` | manage | Can submit restore request for a Cosmos DB database or a container for an account |
| CosmosDB Fleet Operator Role | `35ffec73-9cb8-4593-8718-40d5bc4b7f6f` | manage | Lets you manage Azure CosmosDB Fleets and related child resources |
| CosmosRestoreOperator | `5432c526-bc82-444a-b7ba-57c5b0b5b34f` | manage | Can perform restore action for Cosmos DB database account with continuous backup mode |
| Defender Cloud Secrets Posture | `512ef07a-840c-48d2-9be4-9a30a75a5c70` | manage | Service role that provides permissions for Microsoft Defender Cloud Secrets Posture |
| DocumentDB Account Contributor | `5bd9cd88-fe45-4216-938b-f97437e15450` | manage | Lets you manage DocumentDB accounts, but not access to them. |
| Garnet Data Contributor | `1694e55a-2496-4d07-b005-7259aa3fcbe8` | data | Allows read and write access to all keys within the Garnet resource |
| Garnet Data Owner | `04f6c337-ffae-414c-b00f-3e80c9ab8a2c` | data | Allows read, write, destructive and scripting actions on the Garnet resource |
| Garnet Data Reader | `d9cd91b9-dada-4fa9-9406-454c4659c137` | data | Allows read access to all keys within the Garnet resource |
| Garnet PubSub Data Contributor | `56e95fdc-3337-468d-b964-30d07f2a2018` | data | Allows read and write access to all channels within the Garnet resource |
| Garnet PubSub Data Reader | `da9adf61-39cd-41d5-87a0-30b21f7270d8` | data | Allows read access to all channels within the Garnet resource |
| Garnet Script Data Contributor | `7021ea36-e168-4bc0-af53-88de51d20665` | data | Allows execution and management of scripts on the Garnet resource |

### Microsoft.DurableTask (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Durable Task Data Contributor | `0ad04412-c4d5-4796-b79c-f76d14c8d402` | data | Durable Task role for all data access operations. |
| Durable Task Data Reader | `d6a5505f-6ebb-45a4-896e-ac8274cfc0ac` | data | Read all Durable Task Scheduler data. |
| Durable Task Worker | `80d0d6b0-f522-40a4-8886-a5a11720c375` | data | Used by worker applications to interact with the Durable Task service |

### Microsoft.Edge (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Local Disconnected Operations Role | `478d20ba-a53e-4946-b33c-8078a92f2d0a` | manage | Azure Local Disconnected Operations Role |
| Azure Stack HCI Edge Machine Contributor Role | `1a6f9009-515c-4455-b170-143e4c9ce229` | manage | Microsoft.AzureStackHCI Edge Machine Contributor Role |
| Common Edge Admin | `b256d512-9a3a-4a96-9366-9f54f900e58b` | manage | Common Edge Admin Role |
| Sites Owner | `1cd7e4da-2789-457f-adbe-3e9e84037a93` | manage | Microsoft Edge Sites Owner role - Grants full access to manage all resources, including the ability to assign roles in Azure RBAC. |
| Sites Reader | `59f98be6-0817-488b-831e-36a353c8000b` | read | View all Sites related resources but does not allow you to make any changes. |
| Workload Orchestration Administrator | `cbb820e9-e561-45bb-84c2-ef45d0a13f7d` | manage | Workload Orchestration Administrator Role |
| Workload Orchestration IT Admin | `63304235-eaf4-4c15-8e93-46c483611231` | manage | Grants you access to manage the IT Admin operations for Workload Orchestration |
| Workload Orchestration Solution External Validator | `db9875ba-bd2b-4e98-934d-0daa549a07f0` | manage | Grants you access to fetch targets, solution templates, solutions and update the external validation status |

### Microsoft.EdgeManagement (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Edge Management Copilot User | `53e48117-a530-4075-bcbe-d91913e3bdb8` | manage | Enables users access to Edge Management Copilot. |

### Microsoft.EdgeMarketplace (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| EdgeMarketPlace role | `4b2b8358-764b-4884-85c6-f4b7946d95ad` | manage | Microsoft.EdgeMarketPlace role. |

### Microsoft.EdgeOrder (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Edge Hardware Center Administrator | `9295f069-25d0-4f44-bb6a-3da70d11aa00` | manage | Grants you access to take actions as an edge order administrator |
| Azure Edge On-Site Deployment Engineer | `207bcc4b-86a6-4487-9141-d6c1f4c238aa` | read | Grants you access to take actions as an on-site person to assist in the provisioning of an edge device |

### Microsoft.EdgeOrderPartner (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Edge Order Partner Inventory Manager Service Role | `f24a559b-c2fc-4409-b96e-9af4b0c28ad6` | manage | Manage inventory metadata and inventory links associated with Edge Order Partner scenarios. Enables configuration and control of inventory resources for tracking and fulfillment purposes |

### Microsoft.Elastic (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr Elastic Contributor | `d68eeb8d-afae-4932-a331-203b7957e509` | manage | Provides access to Elastic Control Plane Operations |
| Liftr Elastic Owner | `225efd4d-4ca0-42a1-ae53-5f233ba23c73` | manage | Grants full access to manage Elastic resources |

### Microsoft.ElasticSan (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Container Storage Owner | `95de85bd-744d-4664-9dde-11430bc34793` | manage, assigns roles | Lets you install Azure Container Storage and grants access to its storage resources |
| Elastic SAN Network Admin | `fa6cecf6-5db3-4c43-8470-c540bcb4eafa` | manage | Allows access to create Private Endpoints on SAN resources, and to read SAN resources |
| Elastic SAN Owner | `80dcbedb-47ef-405d-95bd-188a1b4ac406` | manage | Allows for full access to all resources under Azure Elastic SAN including changing network security policies to unblock data path access |
| Elastic SAN Reader | `af6a70f8-3c9f-4105-acf1-d719e9fca4ca` | read | Allows for control path read access to Azure Elastic SAN |
| Elastic SAN Volume Data Contributor | `8da79822-b118-42bc-83c9-789fdbdcd77b` | manage + data | Allows for read and write access to a volume data on Azure Elastic SAN |
| Elastic SAN Volume Group Owner | `a8281131-f312-4f34-8d98-ae12be9f0d23` | manage | Allows for full access to a volume group in Azure Elastic SAN including changing network security policies to unblock data path access |

### Microsoft.EnterpriseKnowledgeGraph (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Graph Owner | `b60367af-1334-4454-b71e-769d9a4f83d9` | manage | Create and manage all aspects of the Enterprise Graph - Ontology, Schema mapping, Conflation and Conversational AI and Ingestions |
| Knowledge Consumer | `ee361c5d-f7b5-4119-b4b6-892157c8f64c` | read | Knowledge Read permission to consume Enterprise Graph Knowledge using entity search and graph query |

### Microsoft.EnterpriseSupport (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| SupportPlan Contributor | `6d6f52ba-a7de-4c56-a58f-522154514fba` | manage | Contributor role for Enterprise Support Resource Provider |

### Microsoft.EventGrid (10)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| ARN Service Event Grid Subscriber Role | `dc0882cc-bc27-4d21-9ea2-f821aaa10fb1` | manage | Allows ARN to subscribe to partner event grid topics |
| EventGrid Contributor | `1e241071-0855-49ea-94dc-649edcd759de` | manage | Lets you manage EventGrid operations. |
| EventGrid Data Contributor | `1d8c3fe3-8864-474b-8749-01e3783e8157` | data | Allows send and receive access to event grid events. |
| EventGrid Data Receiver | `78cbd9e7-9798-4e2e-9b5a-547d9ebb31fb` | data | Allows receive access to event grid events. |
| EventGrid Data Sender | `d5a91429-5739-47e2-a06b-3470a27159e7` | data | Allows send access to event grid events. |
| EventGrid EventSubscription Contributor | `428e0ff0-5e57-4d9c-a221-2c70d0e0a443` | manage | Lets you manage EventGrid event subscription operations. |
| EventGrid EventSubscription Reader | `2414bbcf-6497-4faf-8c65-045460748405` | read | Lets you read EventGrid event subscriptions. |
| EventGrid TopicSpaces Publisher | `a12b0b94-b317-4dcd-84a8-502ce99884c6` | manage + data | Lets you publish messages on topicspaces. |
| EventGrid TopicSpaces Subscriber | `4b0f2fd7-60b4-4eca-896f-4435034f8bf5` | manage + data | Lets you subscribe messages on topicspaces. |
| Key Vault Crypto Service Encryption User | `e147488a-f6f5-4113-8e2d-b22465e65bf6` | manage + data | Read metadata of keys and perform wrap/unwrap operations. Only works for key vaults that use the 'Azure role-based access control' permission model. |

### Microsoft.EventHub (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Event Hubs Data Owner | `f526a384-b230-433a-b45c-95f59c4a2dec` | manage + data | Allows for full access to Azure Event Hubs resources. |
| Azure Event Hubs Data Receiver | `a638d3c7-ab3a-418d-83e6-5f17a39d4fde` | data | Allows receive access to Azure Event Hubs resources. |
| Azure Event Hubs Data Sender | `2b629674-e913-4c01-ae53-ef4638d8f975` | data | Allows send access to Azure Event Hubs resources. |
| Schema Registry Contributor | `5dffeca3-4936-4216-b2bc-10343a5abb25` | manage + data | Read, write, and delete Schema Registry groups and schemas. |
| Schema Registry Reader | `2c56ea50-c6b3-40a6-83c0-9d98858bc7d2` | data | Read and list Schema Registry groups and schemas. |

### Microsoft.Experimentation (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Experimentation Administrator | `7f646f1b-fa08-80eb-a33b-edd6ce5c915c` | data | Experimentation Administrator |
| Experimentation Contributor | `7f646f1b-fa08-80eb-a22b-edd6ce5c915c` | data | Experimentation Contributor |
| Experimentation Metric Contributor | `6188b7c9-7d01-4f99-a59f-c88b630326c0` | data | Allows for creation, writes and reads to the metric set via the metrics service APIs. |
| Experimentation Reader | `49632ef5-d9ac-41f4-b8e7-bbe587fa74a1` | data | Experimentation Reader |
| Experimentation Resource Admin | `548d7e7c-65ee-412b-ae37-2dbb419d4207` | manage | Experimentation Resource Admin |

### Microsoft.GcpConnector (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Gcp Connector contributor role | `a51d5f27-deba-47d1-9ccd-8589014b2e28` | manage | Microsoft.GcpConnector contributor role |

### Microsoft.Genome (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Genome Admin | `ef3729d8-2861-401e-95ae-c7d4845a6097` | manage | Full access to Genome control plane operations only |
| Genome EndUser | `0e91b552-ae32-49ea-9898-317af306aa4b` | data | Full access to Genome control plane and data plane operations |
| Genome SuperAdmin | `27ddfca1-add5-422d-9817-ab0d2d13dc6c` | manage + data | Full access to Genome control plane and data plane operations |

### Microsoft.GuestConfiguration (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Guest Configuration Resource Contributor | `088ab73d-1256-47ae-bea9-9de8e7131f31` | manage | Lets you read, write Guest Configuration Resource. |

### MICROSOFT.HDINSIGHT (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| HDInsight Cluster Admin | `0847e196-2fd2-4c2f-a48c-fca6fd030f44` | manage | Can read, create, modify and delete HDInsight clusters, configuration, extensions, etc. |
| HDInsight Cluster Operator | `61ed4efc-fab3-44fd-b111-e24485cc132a` | manage | Lets you read and modify HDInsight cluster configurations. |
| HDInsight on AKS Cluster Admin | `fd036e6b-1266-47a0-b0bb-a05d04831731` | manage | Grants a user/group the ability to create, delete and manage clusters within a given cluster pool. Cluster Admin can also run workloads, monitor, and manage all user activity on these clusters. |
| HDInsight on AKS Cluster Operator | `bcf28286-af25-4c81-bb6f-351fcab5dbe9` | manage | Grants a user/group the ability to read cluster configurations, resize clusters and run jobs |
| HDInsight on AKS Cluster Pool Admin | `7656b436-37d4-490a-a4ab-d39f838f0042` | manage | Can read, create, modify and delete HDInsight on AKS cluster pools and create clusters |

### Microsoft.HealthBot (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Clinical Coder Data User | `d0a94e7a-d791-4571-b2e0-8bdd8f867544` | data | Allows processing of health data in Clinical Coder |
| Conversation Session User | `b3eb788f-5426-48bd-821d-561701ede368` | data | Allows sending a message to the agent and receive a response, using the conversation session API |
| Health Safeguards Data User | `566f0da3-e2a5-4393-9089-763f8bab8fb6` | data | Allows processing of health data in all available Health Safeguards |
| Healthcare Agent Admin | `f1082fec-a70f-419f-9230-885d2550fb38` | data | Users with admin access can sign in, view and edit all of the bot resources, scenarios and configuration setting including the bot instance keys & secrets. |
| Healthcare Agent Contributer | `13d06eae-ec82-4345-bcd6-c38625ddffbc` | manage | Manage Helathcare Agent resources - list, view details, edit and delete resources. |
| Healthcare Agent Editor | `af854a69-80ce-4ff7-8447-f1118a2e0ca8` | data | Users with editor access can sign in, view and edit all the bot resources, scenarios and configuration setting except for the bot instance keys & secrets and the end-user inputs (including Feedback, Unrecognized utterances and Conversation logs). A read-only access to the bot skills and channels. |
| Healthcare Agent Reader | `eb5a76d5-50e7-4c33-a449-070e7c9c4cf2` | data | Users with reader access can sign in, have read-only access to the bot resources, scenarios and configuration setting except for the bot instance keys & secrets (including Authentication, Data Connection and Channels keys) and the end-user inputs (including Feedback, Unrecognized utterances and Conversation logs). |
| Pro Active Coding Data User | `d622af9a-030e-4f32-8267-419abfd54702` | data | Allows processing of health data in Pro Active Coding |

### Microsoft.HealthcareApis (12)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| DICOM Data Owner | `58a3b984-7adf-4c20-983a-32417c86fbc8` | data | Full access to DICOM data. |
| DICOM Data Reader | `e89c7a3c-2f64-4fa1-a847-3e4c9ba4283a` | data | Read and search DICOM data. |
| FHIR Data Bulk Operator | `804db8d3-32c7-4ad4-a975-3f6f90d5f5f5` | data | Role allows user or principal to perform bulk operations |
| FHIR Data Contributor | `5a1fc7df-4bf1-4951-a576-89034ee01acd` | data | Role allows user or principal full access to FHIR Data |
| FHIR Data Converter | `a1705bd2-3a8f-45a5-8683-466fcfd5cc24` | data | Role allows user or principal to convert data from legacy format to FHIR |
| FHIR Data Exporter | `3db33094-8700-4567-8da5-1501d4e7e843` | data | Role allows user or principal to read and export FHIR Data |
| FHIR Data Importer | `4465e953-8ced-4406-a58e-0f6e3f3b530b` | data | Role allows user or principal to read and import FHIR Data |
| FHIR Data Reader | `4c8d0bbc-75d3-4935-991f-5f3c56d81508` | data | Role allows user or principal to read FHIR Data |
| FHIR Data Writer | `3f88fce4-5892-4214-ae73-ba5294559913` | data | Role allows user or principal to read and write FHIR Data |
| FHIR SMART User | `4ba50f17-9666-485c-a643-ff00808643f0` | data | Role allows user to access FHIR Service according to SMART on FHIR specification |
| Healthcare Apis contributor | `29f61507-bdfb-4987-b629-20033be2d6c3` | manage | Allows all actions on healthcareapis provider resources |
| Search Parameter Manager | `a02f7c31-354d-4106-865a-deedf37fa038` | data | Role allows user or principal access to $status and $reindex to update search parameters |

### Microsoft.HealthcareInterop (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Healthcare Interop Contributor | `585db2ed-219e-4821-a06a-c6c14b602afa` | manage | Allows all actions on healthcare interop provider resources |

### Microsoft.HealthDataAIServices (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| DeID Batch Data Owner | `8a90fa6b-6997-4a07-8a95-30633a7c97b9` | data | Create and manage DeID batch jobs. This role is in preview and subject to change. |
| DeID Batch Data Reader | `b73a14ee-91f5-41b7-bd81-920e12466be9` | data | Read DeID batch jobs. This role is in preview and subject to change. |
| DeID Data Owner | `78e4b983-1a0b-472e-8b7d-8d770f7c5890` | data | Full access to DeID data. This role is in preview and subject to change |
| DeID Realtime Data User | `bb6577c4-ea0a-40b2-8962-ea18cb8ecd4e` | data | Execute requests against DeID realtime endpoint. This role is in preview and subject to change. |

### Microsoft.HybridCompute (17)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Arc Gateway Manager | `f6e92014-8af2-414d-9948-9b1abf559285` | manage | Manage Arc Gateway Resources |
| Azure Arc ScVmm Administrator role | `a92dfd61-77f9-4aec-a531-19858b406c87` | manage | Arc ScVmm VM Administrator has permissions to perform all ScVmm actions. |
| Azure Arc ScVmm VM Contributor | `e582369a-e17b-42a5-b10c-874c387c530b` | manage | Arc ScVmm VM Contributor has permissions to perform all VM actions. |
| Azure Arc VMware Administrator role | `ddc140ed-e463-4246-9145-7c664192013f` | manage | Arc VMware VM Contributor has permissions to perform all connected VMwarevSphere actions. |
| Azure Arc VMware VM Contributor | `b748a06d-6150-4f8a-aaa9-ce3940cd96cb` | manage | Arc VMware VM Contributor has permissions to perform all VM actions. |
| Azure Connected Machine Onboarding | `b64e21ea-ac4e-4cdf-9dc9-5b892992bee7` | manage | Can onboard Azure Connected Machines. |
| Azure Connected Machine Resource Administrator | `cd570a14-e51a-42ad-bac8-bafd67325302` | manage | Can read, write, delete and re-onboard Azure Connected Machines. |
| Azure Connected Machine Resource Manager | `f5819b54-e033-4d82-ac66-4fec3cbf3f4c` | manage | Custom Role for AzureStackHCI RP to manage hybrid compute machines and hybrid connectivity endpoints in a resource group |
| Azure Extension for SQL Server Deployment | `7392c568-9289-4bde-aaaa-b7131215889d` | manage | Microsoft.AzureArcData service role to enable deployment of Azure Extension for SQL Server |
| Azure Stack HCI Administrator | `bda0d508-adf1-4af0-9c28-88919fc3ae06` | manage, assigns roles | Grants full access to the cluster and its resources, including the ability to register Azure Stack HCI and assign others as Azure Arc HCI VM Contributor and/or Azure Arc HCI VM Reader |
| Azure Stack HCI Connected InfraVMs | `c99c945f-8bd1-4fb1-a903-01460aae6068` | manage | Role of Arc Integration for Azure Stack HCI Infrastructure Virtual Machines. |
| Azure Stack HCI VM Contributor | `874d1c73-6003-4e60-a13a-cb31ea190a85` | manage | Grants permissions to perform all VM actions |
| Desktop Virtualization Power On Contributor | `489581de-a3bd-480d-9518-53dea7416b33` | manage | Provide permission to the Azure Virtual Desktop Resource Provider to start virtual machines. |
| Hybrid Server Onboarding | `5d1e5ee4-7c68-4a71-ac8b-0739630a3dfb` | manage | Can onboard new Hybrid servers to the Hybrid Resource Provider. |
| Hybrid Server Resource Administrator | `48b40c6e-82e0-4eb3-90d5-19e40f49b624` | manage | Can read, write, delete, and re-onboard Hybrid servers to the Hybrid Resource Provider. |
| HybridCompute Machine ListAccessDetails Action In-Built Role | `e9701b4d-e6e7-4657-91cd-360a0881d224` | manage | In-Built Role definition that grants permissions to execute the listAccessDetails action on HybridCompute Machines |
| Virtual Machine Local User Login | `602da2ba-a5c2-41da-b01d-5360126ab525` | manage | View Virtual Machines in the portal and login as a local user configured on the arc server |

### Microsoft.HybridConnectivity (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Hybrid Connectivity contributor role | `f0f57965-de58-41bc-ba76-2aaab4d09f30` | manage | Microsoft.HybridConnectivity contributor role |
| Microsoft.AzureStackHCI Device Pool Machine Manager | `b6d9c0f6-d69f-472b-91b4-7a6838c6d1cb` | manage | Microsoft.AzureStackHCI Device Pool Machine Manager |

### Microsoft.HybridContainerService (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Kubernetes Service Arc Cluster Admin Role | `b29efa5f-7782-4dc3-9537-4d5bc70a5e9f` | manage | List cluster admin credential action. |
| Azure Kubernetes Service Arc Cluster User Role | `233ca253-b031-42ff-9fba-87ef12d6b55f` | manage | List cluster user credential action. |
| Azure Kubernetes Service Arc Contributor Role | `5d3f1697-4507-4d08-bb4a-477695db5f82` | manage | Grants access to read and write Azure Kubernetes Services hybrid clusters |
| Azure Kubernetes Service Hybrid Cluster Admin Role | `b5092dac-c796-4349-8681-1a322a31c3f9` | manage | List cluster admin credential action. |
| Azure Kubernetes Service Hybrid Cluster User Role | `fc3f91a1-40bf-4439-8c46-45edbd83563a` | manage | List cluster user credential action. |
| Azure Kubernetes Service Hybrid Contributor Role | `e7037d40-443a-4434-a3fb-8cd202011e1d` | manage | Grants access to read and write Azure Kubernetes Services hybrid clusters |

### Microsoft.HybridNetwork (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Hybrid Network Owner | `9d3ef640-3c86-4e0a-8907-8d361559c012` | manage | Provides owner access to Hybrid Network Resources |

### Microsoft.Impact (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure impact Reporter role | `36e80216-a7e8-4f42-a7e1-f12c98cbaf8a` | manage | built-in role for azure impact write access |
| Azure impact-insight reader | `dfb2f09d-25f8-4558-8986-497084006d7a` | read | built-in role for azure impact-insight read access |
| Connector Reader | `6cdbb904-5ff3-429d-8169-7d7818b91bd8` | read | Read connectors and their associated resources, such as impacts and insights. |
| Connector Writer | `c459b115-f629-486b-b359-35feb5568b83` | manage | Write connectors and have basic customer permissions like reading authorizations, alert rules and resourceGroups |
| Impact Reader | `68ff5d27-c7f5-4fa9-a21c-785d0df7bd9e` | read | Allows read-only access to reported impacts and impact categories |

### Microsoft.IndustryDataLifecycle (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Collaborative Data Contributor | `daa9e50b-21df-454c-94a6-a8050adab352` | manage | Can manage data packages of a collaborative. |
| Collaborative Runtime Operator | `7a6f0e70-c033-4fb1-828c-08514e5f4102` | manage | Can manage resources created by AICS at runtime |

### Microsoft.InferenceService (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Inference Account Operator | `360cab3d-4340-4c96-816d-682fbd52b3e2` | manage | Create, read, modify, and delete inference accounts. This role should be assigned to users who can only manage inference accounts but can't perform inference operations. |
| Inference Account Owner | `76315a85-9e6b-4514-9780-868b1977b64e` | manage + data | Create, read, modify, and delete inference accounts; as well as running inference workloads against those accounts. This role should be assigned to users who need full management capabilities over inference accounts, including the ability to run workloads. |
| Semantic Reranker User | `6c74a7c5-4a87-40f9-bb03-61e49aecbc78` | data | Execute semantic reranking operations against registered inference accounts. This role should be assigned to users who need to run semantic reranking workloads but do not need to manage the accounts themselves. |

### Microsoft.IntelligentSystems (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Intelligent Systems Account Contributor | `03a6d094-3444-4b3d-88af-7477090a9e5e` | manage | Lets you manage Intelligent Systems accounts, but not access to them. |

### Microsoft.IoTFirmwareDefense (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Firmware Analysis Admin | `9c1607d1-791d-4c68-885d-c7b7aaff7c8a` | manage | Administrative user that can upload/view firmwares & configure firmware workspaces |
| Firmware Analysis Reader | `2a94a2fd-3c4f-45d1-847d-6585ba88af94` | manage | View firmware images but not upload them or perform any workspace configuration |
| Firmware Analysis User | `53b2724d-1e51-44fa-b586-bcace0c82609` | manage | Upload and analyze firmware images but not perform any workspace configuration |

### Microsoft.KeyVault (14)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Key Vault Administrator | `00482a5a-887f-4fb3-b363-3b7fe8e74483` | manage + data | Perform all data plane operations on a key vault and all objects in it, including certificates, keys, and secrets. Cannot manage key vault resources or manage role assignments. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Certificate User | `db79e9a7-68ee-4b58-9aeb-b90e7c24fcba` | data | Read certificate contents. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Certificates Officer | `a4417e6f-fecd-4de8-b567-7b0420556985` | manage + data | Perform any action on the certificates of a key vault, except manage permissions. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Contributor | `f25e0fa2-a7c8-4377-a976-54943a77a395` | manage | Lets you manage key vaults, but not access to them. |
| Key Vault Crypto Officer | `14b46e9e-c2b7-41b4-b07b-48a6ebf60603` | manage + data | Perform any action on the keys of a key vault, except manage permissions. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Crypto Service Release User | `08bbd89e-9f13-488c-ac41-acfcb10c90ab` | data | Release keys. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Crypto User | `12338af0-0e69-4776-bea7-57ae8d297424` | data | Perform cryptographic operations using keys. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Data Access Administrator | `8b54135c-b56d-4d72-a534-26097cfdc8d8` | manage, assigns roles | Manage access to Azure Key Vault by adding or removing role assignments for the Key Vault Administrator, Key Vault Certificates Officer, Key Vault Crypto Officer, Key Vault Crypto Service Encryption User, Key Vault Crypto User, Key Vault Reader, Key Vault Secrets Officer, or Key Vault Secrets User roles. Includes an ABAC condition to constrain role assignments. |
| Key Vault Purge Operator | `a68e7c17-0ab2-4c09-9a58-125dae29748c` | manage | Allows permanent deletion of soft-deleted vaults. |
| Key Vault Reader | `21090545-7ca7-4776-b22c-e363652d74d2` | manage + data | Read metadata of key vaults and its certificates, keys, and secrets. Cannot read sensitive values such as secret contents or key material. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Secrets Officer | `b86a8fe4-44ce-4948-aee5-eccb2c155cd7` | manage + data | Perform any action on the secrets of a key vault, except manage permissions. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Key Vault Secrets User | `4633458b-17de-408a-b874-0445c86b69e6` | data | Read secret contents. Only works for key vaults that use the 'Azure role-based access control' permission model. |
| Managed HSM contributor | `18500a29-7fe2-46b2-a342-b16a415e101d` | manage | Lets you manage managed HSM pools, but not access to them. |
| Operator Nexus Key Vault Writer Service Role (Preview) | `44f0a1a8-6fea-4b35-980a-8ff50c487c97` | data | (Preview) Provides Azure Operator Nexus services the ability to write to a Key Vault. This role is in preview and subject to change. |

### Microsoft.Kubernetes (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Arc Enabled Kubernetes Cluster User Role | `00493d72-78f6-4148-b6c5-d3ce8e4799dd` | manage | List cluster user credentials action. |
| Azure Arc Kubernetes Admin | `dffb1e0c-446f-4dde-a09f-99eb5cc68b96` | manage + data | Lets you manage all resources under cluster/namespace, except update or delete resource quotas and namespaces. |
| Azure Arc Kubernetes Cluster Admin | `8393591c-06b9-48a2-a542-1bd6b377f6a2` | manage + data | Lets you manage all resources in the cluster. |
| Azure Arc Kubernetes Viewer | `63f0a09d-1495-4db4-a681-037d84835eb4` | manage + data | Lets you view all resources in cluster/namespace, except secrets. |
| Azure Arc Kubernetes Writer | `5b999177-9696-4545-85c7-50de3797e5a1` | manage + data | Lets you update everything in cluster/namespace, except (cluster)roles and (cluster)role bindings. |
| Microsoft.Kubernetes connected cluster role | `5548b2cf-c94c-4228-90ba-30851930a12f` | manage | Microsoft.Kubernetes connected cluster role. |

### Microsoft.KubernetesConfiguration (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Arc VMware Private Clouds Onboarding | `67d33e57-3129-45e6-bb0b-7cc522f762fa` | manage | Azure Arc VMware Private Clouds Onboarding role has permissions to provision all the required resources for onboard and deboard vCenter instances to Azure. |
| Azure Container Storage Contributor | `95dd08a6-00bd-4661-84bf-f6726f83a4d0` | manage, assigns roles | Lets you install Azure Container Storage and manage its storage resources |
| Azure Native Dynatrace Agent Management Role | `55077723-1b30-4603-a70b-68de134cfa20` | manage | Grants access to manage Dynatrace Agent on compute resources |
| Defender Kubernetes Agent Operator | `8bb6f106-b146-4ee6-a3f9-b9c5a96e0ae5` | manage | Grants Microsoft Defender for Cloud permissions to provision the Kubernetes defender security agent |
| Flux Configurations Contributor | `61eb6405-5f4a-440b-ad03-fe06c5c85e44` | manage | Can create, update, get, list and delete Flux Configurations |
| Kubernetes Cluster - Azure Arc Onboarding | `34e09817-6cbe-4d01-b1a2-e0eac5743d41` | manage | Role definition to authorize any user/service to create connectedClusters resource |
| Kubernetes Extension Contributor | `85cb6faf-e071-4c9b-8136-154b5a04f717` | manage | Can create, update, get, list and delete Kubernetes Extensions, and get extension async operations |
| Kubernetes Namespace User | `ba79058c-0414-4a34-9e42-c3399d80cd5a` | manage | Allows a user to read namespace resources and retrieve kubeconfig for the cluster |

### Microsoft.KubernetesRuntime (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Kubernetes Runtime Storage Class Contributor Role | `0cd9749a-3aaf-4ae5-8803-bd217705bf3b` | manage | Read, write, and delete Kubernetes Runtime storage classes in an Arc connected Kubernetes cluster |
| KubernetesRuntime Load Balancer Contributor Role | `1a5682fc-4f12-4b25-927e-e8cfed0c539e` | manage | Read, write, and delete load balancers in an Arc connected Kubernetes cluster |

### Microsoft.LabServices (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Lab Assistant | `ce40b423-cede-4313-a93f-9b28290b72e1` | manage | The lab assistant role |
| Lab Contributor | `5daaa2af-1fe8-407c-9122-bba179798270` | manage + data | The lab contributor role |
| Lab Creator | `b97fb8bc-a8b2-4522-a38b-dd33c7e65ead` | manage + data | Lets you create new labs under your Azure Lab Accounts. |
| Lab Operator | `a36e6959-b6be-4b12-8e9f-ef4b474d304d` | manage | The lab operator role |
| Lab Services Contributor | `f69b8690-cc87-41d6-b77a-a4bc3c0a966f` | manage + data | The lab services contributor role |
| Lab Services Reader | `2a5c394f-5eb7-4d4f-9c8e-e8eae39faebc` | manage | The lab services reader role |

### Microsoft.LoadTestService (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Load Test Contributor | `749a398d-560b-491b-bb21-08924219302e` | manage + data | View, create, update, delete and execute load tests. View and list load test resources but can not make any changes. |
| Load Test Owner | `45bb0b16-2f0c-4e78-afaa-a07599b003f6` | manage + data | Execute all operations on load test resources and load tests |
| Load Test Reader | `3ae3fb29-0000-4ccd-bf80-542e7b26e081` | manage + data | View and list all load tests and load test resources but can not make any changes |
| Playwright Workspace Contributor | `78cf819f-0969-4ebe-8759-015c6efcd5bf` | manage | View and list Playwright Workspace resources but can not make any changes. Can manage service access tokens and execute Playwright tests. |
| Playwright Workspace Owner | `45265627-32f7-4da4-9ab0-b1cb0e9ec70b` | manage | Perform all operations on Playwright Workspace resources. Can manage service access tokens and execute Playwright tests. |
| Playwright Workspace Reader | `19d36063-d00b-4ea5-a1ac-a7c4926a0b78` | read | View and list all Playwright Workspace resources and tests but can not make any changes. |

### Microsoft.Logic (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Integration Service Environment Contributor | `a41e2c5b-bd99-4a07-88f4-9bf657a760b8` | manage | Lets you manage integration service environments, but not access to them. |
| Integration Service Environment Developer | `c7aa55d3-1abb-444a-a5ca-5e51e485d6ec` | manage | Allows developers to create and update workflows, integration accounts and API connections in integration service environments. |
| Logic App Operator | `515c2055-d9d4-4321-b1b9-bd0c9a0f79fe` | manage | Lets you read, enable and disable logic app. |
| Microsoft Sentinel Automation Contributor | `f4c81013-99ee-4d62-a7ee-b3f1f648599a` | manage | Microsoft Sentinel Automation Contributor |
| Microsoft Sentinel Playbook Operator | `51d6186e-6489-4900-b93f-92e23144cca5` | manage | Microsoft Sentinel Playbook Operator |

### Microsoft.MachineLearningServices (10)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| AI Model Scanner Operator | `8b9beb50-e28c-4879-8472-24c9d328085f` | read | Grants Microsoft Defender for AI access to AI services and resources. |
| Azure AI Developer | `64702f94-c441-49e6-a78b-ef80e0188fee` | manage + data | Can perform all actions within an Azure Machine Learning workspace besides managing the workspace itself. For Foundry project access, use the Foundry User or Foundry Owner roles instead. |
| Azure AI Enterprise Networking Outbound Rules Operator | `25cabde7-1a6c-4350-8877-cb6fe59f1399` | manage | A Built-in role that can authorize users to access and update the managed network settings of a machine learning workspace. |
| Azure AI Safety Evaluator | `11102f94-c441-49e6-a78b-ef80e0188abc` | manage | This role can perform all actions under workspace evaluations and simulations. |
| Azure Machine Learning Workspace Connection Secrets Reader | `ea01e6af-a1c1-4350-9563-ad00f8c72ec5` | manage | Can list workspace connection secrets |
| AzureML Compute Operator | `e503ece1-11d0-4e8e-8e2c-7a6c3bf38815` | manage | Can access and perform CRUD operations on Machine Learning Services managed compute resources (including Notebook VMs). |
| AzureML Data Scientist | `f6c7c914-8db3-469d-8ca1-694a8f32e121` | manage | Can perform all actions within an Azure Machine Learning workspace, except for creating or deleting compute resources and modifying the workspace itself. |
| AzureML Metrics Writer (preview) | `635dd51f-9968-44d3-b7fb-6d9a6bd613ae` | manage | Lets you write metrics to AzureML workspace |
| AzureML Registry User | `1823dd4f-9b8c-4ab6-ab4e-7397a3684615` | manage | Can perform all actions on Machine Learning Services Registry assets as well as get Registry resources. |
| Data Labeling - Labeler | `c6decf44-fd0a-444c-a844-d653c394e7ab` | manage | Can label data in Labeling. |

### Microsoft.Maintenance (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Scheduled Patching Contributor | `cd08ab90-6b14-449c-ad9a-8f8e549482c6` | manage | Provides access to manage maintenance configurations with maintenance scope InGuestPatch and corresponding configuration assignments |

### Microsoft.ManagedIdentity (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Red Hat OpenShift Federated Credential | `ef318e2a-8334-4a05-9e4a-295a196c6a6e` | manage | Create, update and delete federated credentials on user assigned managed identities in order to build a trust relationship between the managed identity, OpenID Connect (OIDC), and the service account. |
| Managed Identity Contributor | `e40ec5ca-96e0-45a2-b4ff-59039f2c2b59` | manage | Create, Read, Update, and Delete User Assigned Identity |
| Managed Identity Federated Identity Credential Contributor | `7e559ce2-48d7-4b27-9128-fa1b247f1308` | manage | Create, Read, Update, and Delete User Assigned Identity Federated Identity Credentials(FIC) |
| Managed Identity Operator | `f1a07417-d97a-45cb-824c-7a7467783830` | manage | Read and Assign User Assigned Identity |

### Microsoft.ManagedNetworkFabric (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Nexus Network Fabric Owner | `46c70067-0f50-457f-8137-2449c90de518` | manage | Provides owner access to nexus network fabric resources |
| Nexus Network Fabric Service Reader | `05fdd44c-adc6-4aff-981c-61041f0c929a` | manage | Read-only access to Nexus Network Fabric Service |
| Nexus Network Fabric Service Writer | `a5eb8433-97a5-4a06-80b2-a877e1622c31` | manage | Read-write access to Nexus Network Fabric Service |

### Microsoft.ManagedServices (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Managed Services Registration assignment Delete Role | `91c1777a-f3dc-4fae-b103-61d183457e46` | manage | Managed Services Registration Assignment Delete Role allows the managing tenant users to delete the registration assignment assigned to their tenant. |

### Microsoft.Maps (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Maps Contributor | `dba33070-676a-4fb0-87fa-064dc56ff7fb` | manage | Grants access all Azure Maps resource management. |
| Azure Maps Data Contributor | `8f5e0ce6-4f7b-4dcf-bddf-e6f48634a204` | data | Grants access to read, write, and delete access to map related data from an Azure maps account. |
| Azure Maps Data Read and Batch Role | `d6470a16-71bd-43ab-86b3-6f3a73f4e787` | data | This role can be used to assign read and batch actions on Azure Maps. |
| Azure Maps Data Reader | `423170ca-a8f6-4b0f-8487-9e4eb8f49bfa` | data | Grants access to read map related data from an Azure maps account. |
| Azure Maps Search and Render Data Reader | `6be48352-4f82-47c9-ad5e-0acacefdb005` | data | Grants access to very limited set of data APIs for common visual web SDK scenarios. Specifically, render and search data APIs. |

### Microsoft.MessagingCatalog (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Messaging Catalog Data Owner | `f27b7598-bc64-41f7-8a44-855ff16326c2` | manage + data | Allows for full access to Azure Messaging Catalog resources. |

### Microsoft.MessagingConnectors (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Messaging Connectors Owner | `ff478a4e-8633-416e-91bc-ec33ce7c9516` | manage + data | Allows for full access to Azure Messaging Connectors resources. |

### Microsoft.Mission (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Community Contributor Role | `49435da6-99fe-48a5-a235-fc668b9dc04a` | manage | Community Contributor Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Community Owner Role | `5e28a61e-8040-49db-b175-bb5b88af6239` | manage | Community Owner Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Community Reader Role | `e6aadb6b-e64f-41c0-9392-d2bba3bc3ebc` | manage | Community Reader Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Enclave Approver Role | `2142ea27-02ad-4094-bfea-2dbac6d24934` | manage | Read all resources in Azure Virtual Enclaves and Approve approval requests within the Enclave |
| Enclave Contributor Role | `19feefae-eacc-4106-81fd-ac34c0671f14` | manage | Enclave Contributor Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Enclave Owner Role | `3d5f3eff-eb94-473d-91e3-7aac74d6c0bb` | manage | Enclave Owner Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Enclave Reader Role | `86fede04-b259-4277-8c3e-e26b9865abd8` | read | Enclave Reader Role to access the resources of Microsoft.Mission stored with RPSAAS. |
| Virtual Enclave Owner Role | `1abf4029-2200-4343-800c-e4c4c01eddbd` | manage | Virtual Enclave Owner Role to access the resources of Microsoft.Mission stored with RPSAAS. |

### Microsoft.MixedReality (10)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Object Anchors Account Owner | `ca0835dd-bacc-42dd-8ed2-ed5e7230d15b` | data | Provides user with ingestion capabilities for an object anchors account. |
| Object Anchors Account Reader | `4a167cdf-cb95-4554-9203-2347fe489bd9` | data | Lets you read ingestion jobs for an object anchors account. |
| Object Understanding Account Owner | `4dd61c23-6743-42fe-a388-d8bdd41cb745` | data | Provides user with ingestion capabilities for Azure Object Understanding. |
| Object Understanding Account Reader | `d18777c0-1514-4662-8490-608db7d334b6` | data | Lets you read ingestion jobs for an object understanding account. |
| Remote Rendering Administrator | `3df8b902-2a6f-47c7-8cc5-360e9b272a7e` | data | Provides user with conversion, manage session, rendering and diagnostics capabilities for Azure Remote Rendering |
| Remote Rendering Client | `d39065c4-c120-43c9-ab0a-63eed9795f0a` | data | Provides user with manage session, rendering and diagnostics capabilities for Azure Remote Rendering. |
| Spatial Anchors Account Contributor | `8bbe83f1-e2a6-4df7-8cb4-4e04d4e5c827` | data | Lets you manage spatial anchors in your account, but not delete them |
| Spatial Anchors Account Owner | `70bbe301-9835-447d-afdd-19eb3167307c` | data | Lets you manage spatial anchors in your account, including deleting them |
| Spatial Anchors Account Reader | `5d51204f-eb77-4b1c-b86a-2ec626c49413` | data | Lets you locate and read properties of spatial anchors in your account |
| SpatialMapsAccounts Account Owner | `e9c9ed2b-2a99-4071-b2ff-5b113ebf73a1` | data | Lets you manage data in your account, including deleting them |

### Microsoft.Monitor (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Monitor Pipeline Contributor | `679dc20a-52e8-4ac0-a23c-3b557dfb1e24` | manage | Manage Azure Monitor Pipeline resources, providing full read and write access to pipeline configurations and monitoring features. |
| Azure Monitor Pipeline Reader | `2d50f159-7b96-4f1e-8fc7-fee6957ab7cc` | read | Read Azure Monitor Pipeline resources, including pipeline configurations and monitoring features. |
| Monitoring Data Reader | `b0d8363b-8ddd-447d-831f-62ca05bff136` | data | Can access the data in an Azure Monitor Workspace. |

### Microsoft.NetApp (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure NetApp Files Administrator | `f5db7409-a2c6-4d0c-8cf4-412ac01a38df` | manage | Allows full administrative access to Azure NetApp Files operations |
| Azure NetApp Files Reader | `bafa5965-3211-483c-a7b7-027648c789e9` | manage | Allows read-only discovery operations for Azure NetApp Files resources |

### Microsoft.Network (42)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Avere Contributor | `4f8fab4f-1852-4a58-a46a-8eaf358af14a` | manage + data | Can create and manage an Avere vFXT cluster. |
| Avere Operator | `c025889f-8102-4ebf-b32c-fc0c6f0c6bd9` | manage + data | Used by the Avere vFXT cluster to manage the cluster |
| AVS on Fleet VIS Role | `49fc33c1-886f-4b21-a00e-1d9993234734` | manage | Do not remove this role from your resource because it is critical to enable your AVS private cloud to operate. If the role is removed, it will cause your AVS private cloud control plane to no longer operate correctly. The role is used to enable the AVS private cloud control plane to inject address prefix changes of the private clouds attached virtual network to SDN and support peering sync feature. This role is not intended for use cases outside of assignment to the associated AVS identity in your entra-id tenant. |
| AVS Orchestrator Role | `d715fb95-a0f0-4f1c-8be6-5ad2d2767f67` | manage | Do not remove this role from your resource group because it is critical to enable your AVS private cloud to operate. If the role is removed, it will cause your AVS private cloud control plane to no longer operate correctly. The role is used to enable the AVS private cloud control plane to create the supporting resources in the resource group of the private clouds attached virtual network and bind them to the attached virtual network. This role is not intended for use cases outside of assignment to the associated AVS identity in your entra-id tenant. |
| Azure Center for SAP solutions administrator | `7b0c7e81-271f-4c71-90bf-e30bdfdbc2f7` | manage + data | This role provides read and write access to all capabilities of Azure Center for SAP solutions. |
| Azure Center for SAP solutions reader | `05352d14-a920-4328-a0de-4cbe7430e26b` | read | This role provides read access to all capabilities of Azure Center for SAP solutions. |
| Azure Center for SAP solutions service role | `aabbc5dd-1af0-458b-a942-81af88f9c138` | manage | Azure Center for SAP solutions service role - This role is intended to be used for providing the permissions to user assigned managed identity. Azure Center for SAP solutions will use this identity to deploy and manage SAP systems. |
| Azure Container Storage Operator | `08d4c71a-cc63-4ce4-a9c8-5dd251b4d619` | manage | Role required by a Managed Identity for Azure Container Storage operations |
| Azure Kubernetes Fleet Manager Hub Agent Role | `de2b316d-7a2c-4143-b4cd-c148f6a355a1` | manage | Grants access to Azure resources needed by Azure Kubernetes Fleet Manager hub agents. |
| Azure Kubernetes Service Policy Add-on Deployment | `18ed5180-3e48-46fd-8541-4ea054d57064` | manage | Deploy the Azure Policy add-on on Azure Kubernetes Service clusters |
| Azure Local Migrate Owner | `fd8ea4d5-6509-4db0-bada-356ab233b4fb` | manage, assigns roles | Grants full access to create and manage Azure Local based Azure Migrate projects including appliance-based discovery and execution of migrations; Also grants ability to assign Azure Migrate Local specific roles in Azure RBAC |
| Azure Migrate Decide and Plan Expert | `7859c0b0-0bb9-4994-bd12-cd529af7d646` | manage | Grants restricted access on Azure Migrate project to only perform planning operations including appliance-based discovery, managing inventory, identifying server dependencies, creation of business case & assessment reports. |
| Azure Migrate Owner | `fd8ea4d5-6509-4db0-bada-356ab233b4fa` | manage, assigns roles | Grants full access to create and manage Azure Migrate projects including appliance-based discovery, creation of business case & assessment report and execution of migrations; Also grants ability to assign Azure Migrate specific roles in Azure RBAC. |
| Azure Red Hat OpenShift Cloud Controller Manager | `a1f96423-95ce-4224-ab27-4e3dc72facd4` | manage | Manage and update the cloud controller manager deployed on top of OpenShift. |
| Azure Red Hat OpenShift Cluster Ingress Operator | `0336e1d3-7a87-462b-b6db-342b63f7802c` | manage | Manage and configure the OpenShift router. |
| Azure Red Hat OpenShift File Storage Operator | `0d7aedc0-15fd-4a67-a412-efad370c947e` | manage | Install Container Storage Interface (CSI) drivers that enable your cluster to use Azure Files. Set OpenShift cluster-wide storage defaults to ensure a default storageclass exists for clusters. |
| Azure Red Hat OpenShift First Party Network | `42f3c60f-e7b1-46d7-ba56-6de681664342` | manage | Grant ARO Classic First Party Service Principal or managed identity required network permissions. |
| Azure Red Hat OpenShift Hosted Control Planes Control Plane Operator | `fc0c873f-45e9-4d0d-a7d1-585aab30c6ed` | read | Enables the control plane operator to read resources necessary for OpenShift cluster. |
| Azure Red Hat OpenShift Hosted Control Planes Service Managed Identity | `c0ff367d-66d8-445e-917c-583feb0ef0d4` | manage | Azure Red Hat OpenShift Hosted Control Planes Service Managed Identity |
| Azure Red Hat OpenShift Machine API Operator | `0358943c-7e01-48ba-8889-02cc51d78637` | manage | Manage the lifecycle of specific-purpose custom resource definitions (CRD), controllers, and Azure RBAC objects that extend the Kubernetes API to declares the desired state of machines in a cluster. |
| Azure Red Hat OpenShift Network Operator | `be7a6435-15ae-4171-8f30-4a343eff9e8f` | manage | Install and upgrade the networking components on an OpenShift cluster. |
| Azure Red Hat OpenShift Service Operator | `4436bae4-7702-4c84-919b-c4069ff25ee2` | manage | Maintain machine health, network configuration, monitoring, and other features that are specific to an OpenShift cluster's continued functionality as a managed service. |
| Defender Servers P2 | `1dc24dd8-b00e-4344-837c-58b193cd23c7` | manage | Defender Servers P2 |
| DNS Resolver Contributor | `0f2ebee7-ffd4-4fc0-b3b7-664099fdad5d` | manage | Lets you manage DNS resolver resources. |
| DNS Zone Contributor | `befefa01-2a29-4197-83a8-272ff33ce314` | manage | Lets you manage DNS zones and record sets in Azure DNS, but does not let you control who has access to them. |
| Domain Services Contributor | `eeaeda52-9324-47f6-8069-5d5bade478b2` | manage | Can manage Azure AD Domain Services and related network configurations |
| Domain Services Reader | `361898ef-9ed1-48c2-849c-a832951106bb` | read | Can view Azure AD Domain Services and related network configurations |
| IPAM Pool User | `7b3e853f-ad5d-4fb5-a7b8-56a3581c7037` | manage | Read IPAM Pools and child resources. Create and remove associations. This role is in preview and subject to change. |
| LocalNGFirewallAdministrator role | `a8835c7d-b5cb-47fa-b6f0-65ea10ce07a2` | manage | Allows user to create, modify, describe, or delete NGFirewalls. |
| Network Contributor | `4d97b98b-1d4f-4787-a291-c67834d212e7` | manage | Lets you manage networks, but not access to them. |
| Oracle.Database Owner Built-in Role | `4562aac9-b209-4bd7-a144-6d7f3bb516f4` | manage | Grants full access to manage all Oracle.Database resources |
| Private DNS Zone Contributor | `b12aa53e-6015-4669-85d0-8515ebb3ae7f` | manage | Lets you manage private DNS zone resources, but not the virtual networks they are linked to. |
| SQL Managed Instance Contributor | `4939a1f6-9ae0-4e48-a1e0-f2cbe897382d` | manage | Lets you manage SQL Managed Instances and required network configuration, but can’t give access to others. |
| Storage Account Contributor | `17d1049b-9a84-46fb-8f53-869881c3d3ab` | manage | Lets you manage storage accounts, including accessing storage account keys which provide full access to storage account data. |
| Traffic Manager Contributor | `a4b10055-b0c7-44c2-b00f-c7b5b3550cf7` | manage | Lets you manage Traffic Manager profiles, but does not let you control who has access to them. |
| Virtual Machine Administrator Login | `1c0163c0-47e6-4577-8991-ea5c82e286e4` | manage + data | View Virtual Machines in the portal and login as administrator |
| Virtual Machine Contributor | `9980e02c-c2be-4d73-94e8-173b1dc7cf3c` | manage | Lets you manage virtual machines, but not access to them, and not the virtual network or storage account they're connected to. |
| Virtual Machine Data Access Administrator (preview) | `66f75aeb-eabe-4b70-9f1e-c350c4c9ad04` | manage, assigns roles | Manage access to Virtual Machines by adding or removing role assignments for the Virtual Machine Administrator Login and Virtual Machine User Login roles. Includes an ABAC condition to constrain role assignments. |
| Virtual Machine User Login | `fb879df8-f326-4884-b1cf-06f3ad86be52` | manage + data | View Virtual Machines in the portal and login as a regular user. |
| VM Restore Operator | `dfce8971-25e3-42e3-ba33-6055438e3080` | manage + data | Create and Delete resources during VM Restore. This role is in preview and subject to change. |
| Windows 365 Network Interface Contributor | `1f135831-5bbe-4924-9016-264044c00788` | manage | This role is used by Windows 365 to provision required network resources and join Microsoft-hosted VMs to network interfaces. |
| Windows 365 Network User | `7eabc9a4-85f7-4f71-b8ab-75daaccc1033` | manage | This role is used by Windows 365 to read virtual networks and join the designated virtual networks. |

### Microsoft.NetworkCloud (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Operator Nexus Compute Contributor Role (Preview) | `4aa368ec-fba9-4e93-81ed-396b3d461cc5` | manage | (Preview) Manage and configure Azure Operator Nexus infrastructure resources. This role is in preview and subject to change. |
| Operator Nexus Owner (Preview) | `77be276d-fb44-4f3b-beb5-9bf03c4cd2d3` | manage | (Preview) This role allows full access to Azure Operator Nexus Network Cloud resources. This role is in preview and subject to change. |

### Microsoft.NexusIdentity (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Nexus Identity Owner | `374a1cc6-96cb-4946-8d8b-a41054c8ae97` | manage | Provides owner access to nexusidentity resources |

### Microsoft.Notebooks (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Notebooks NotebookProxy Contributor | `063e4498-230d-40a9-be9b-037f35f982b5` | manage | Can create, read, update, delete NotebookProxy resources and manage their credentials under Microsoft.Notebooks. |

### Microsoft.OffAzureSpringBoot (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft.OffAzureSpringBoot Service Owner | `79732128-7761-4733-aebf-35590da9f29b` | manage | Full access to Azure Microsoft.OffAzureSpringBoot Service REST APIs |

### Microsoft.OnlineExperimentation (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Online Experimentation Contributor | `2c7a01fe-5518-4a42-93c2-658e45441691` | manage | Grants permissions for all management operations to Online Experimentation resources. |
| Online Experimentation Data Owner | `53747cdd-e97c-477a-948c-b587d0e514b2` | data | Allows full access to Online Experimentation data. |
| Online Experimentation Data Reader | `1363e94d-546f-4fe9-8434-b0eefb292d59` | data | Allows read access to Online Experimentation data. |
| Online Experimentation Reader | `58b80de8-4b34-424c-9e47-23faf0f7cfe2` | read | Grants permission for read operations to Online Experimentation resources. |

### Microsoft.OperationalInsights (14)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Data Purger | `150f5e0c-0603-4f03-8c7f-cf70034c4e90` | manage | Can purge analytics data |
| Defender Unified RBAC Data Manager | `40ead2a5-466e-4039-8a80-325542d9d2dd` | manage | Defender Unified RBAC Data Manager. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Defender Unified RBAC Reader | `78b7345a-1e1b-483a-ac62-62228c6ea89d` | manage + data | Defender Unified RBAC Reader. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Defender Unified RBAC Scoped Reader | `d56b031f-8d90-4376-9231-b5c94fce88ef` | data | Defender Unified RBAC Scoped Reader. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Essential Machine Management Administrator | `34013b0a-565b-43aa-8755-1b7c286f6cf7` | manage | Can managed Essential Machine Management resources for subscriptions |
| Kubernetes Agent Subscription Level Operator | `ada52afe-776a-4b4d-a8f2-55670d3d8178` | manage | Grants Microsoft Defender for Cloud subscription level permissions needed to activate Containers plan |
| Log Analytics Contributor | `92aaf0da-9dab-42b6-94a3-d43ce8d16293` | manage + data | Log Analytics Contributor can read all monitoring data and edit monitoring settings. Editing monitoring settings includes adding the VM extension to VMs; reading storage account keys to be able to configure collection of logs from Azure Storage; adding solutions; and configuring Azure diagnostics on all Azure resources. |
| Log Analytics Data Reader | `3b03c2da-16b3-4a49-8834-0f8130efdd3b` | data | Log Analytics Data Reader can query and search the logs it is allowed to view over Log Analytics workspaces and tables |
| Log Analytics Reader | `73c42c96-874c-492b-b04d-ab87d138a893` | manage + data | Log Analytics Reader can view and search all monitoring data as well as and view monitoring settings, including viewing the configuration of Azure diagnostics on all Azure resources. |
| Microsoft Sentinel Contributor | `ab8e14d6-4a74-4a29-9ba8-549422addade` | manage | Microsoft Sentinel Contributor |
| Microsoft Sentinel Reader | `8d289c81-5878-46d4-8554-54e1e3d8b5cb` | manage | Microsoft Sentinel Reader |
| Monitoring Reader | `43d0d8ad-25c7-4714-9337-8ba259a9fe05` | manage | Can read all monitoring data. |
| Privileged Monitoring Data Reader | `dbc9c667-e97f-4491-aee6-90b9cf960190` | data | Privileged Monitoring Data Reader can query and search the logs it is allowed to view over Log Analytics workspaces and tables, including protected tables |
| Security Admin | `fb1c8493-542b-48eb-b624-b4c8fea62acd` | manage | Security Admin Role |

### Microsoft.Orbital (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| GeoCatalog Administrator | `c9c97b9c-105d-4bb5-a2a7-7d15666c2484` | manage | Grants full access to manage GeoCatalogs, but does not allow you to assign roles in Azure RBAC. |
| GeoCatalog Reader | `b7b8f583-43d0-40ae-b147-6b46f53661c1` | manage | View GeoCatalogs, but does not allow you to make any changes. |

### Microsoft.PlayFab (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| PlayFab Contributor | `0c8b84dc-067c-4039-9615-fa1a4b77c726` | manage | Provides contributor access to PlayFab resources |
| PlayFab Reader | `a9a19cc5-31f4-447c-901f-56c0bb18fcaf` | read | Provides read access to PlayFab resources |

### Microsoft.PolicyInsights (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Policy Enrollments Contributor | `285ce6d6-fa11-43bd-94ef-42a9b3740bfd` | manage | Allows the creation and modification of policy enrollments |
| Policy Insights Data Writer (Preview) | `66bb4e9e-b016-4a94-8249-4c0511c2be84` | data | Allows read access to resource policies and write access to resource component policy events. |
| Resource Policy Contributor | `36243c78-bf99-498c-9df9-86d9f8d28608` | manage | Users with rights to create/modify resource policy, create support ticket and read resources/hierarchy. |

### Microsoft.Portal (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Portal Dashboard Writer Role | `78eacb5e-e318-4560-85a9-e6a724ca60c9` | manage | Can write an Azure Portal Dashboard |

### Microsoft.PowerBI (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft PowerBI Tenant Operations Role | `8c87871d-6201-42da-abb1-1c0c985ff71c` | manage | Allows management of tenant operations |

### Microsoft.PowerPlatform (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Power Platform Account Contributor | `2593f4c7-8bf4-4fff-9804-2ee069b41902` | manage | Create, Read, Update, and Delete Power Platform Account resources |
| Power Platform Enterprise Policy Contributor | `babe7770-cdbc-4f46-9bd7-b90b34842946` | manage | Create, Read, Update, and Delete Power Platform Enterprise Policy resources |

### Microsoft.ProgrammableConnectivity (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Programmable Connectivity Gateway Dataplane User | `c20923c5-b089-47a5-bf67-fd89569c4ad9` | manage + data | Allows access to all Gateway dataplane APIs. |

### Microsoft.ProjectBabylon (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Project Babylon Data Curator | `9ef4ef9c-a049-46b0-82ab-dd8ac094c889` | data | The Microsoft.ProjectBabylon data curator can create, read, modify and delete catalog data objects and establish relationships between objects. This role is in preview and subject to change. |
| Project Babylon Data Reader | `c8d896ba-346d-4f50-bc1d-7d1c84130446` | data | The Microsoft.ProjectBabylon data reader can read catalog data objects. This role is in preview and subject to change. |
| Project Babylon Data Source Administrator | `05b7651b-dc44-475e-b74d-df3db49fae0f` | data | The Microsoft.ProjectBabylon data source administrator can manage data sources and data scans. This role is in preview and subject to change. |

### Microsoft.ProviderHub (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| ProviderHub Contributor | `a3ab03bc-5350-42ff-b0d5-00207672db55` | manage | Allows you to create and manage Microsoft.ProviderHub resources through the Resource Provider Platform. Does not allow you to assign roles in Azure RBAC. |
| ProviderHub Reader | `4d8c6f2e-3fd6-4d40-826e-93e3dc4c3fc1` | read | Allows you to view all Microsoft.ProviderHub resources created through the Resource Provider Platform, but does not allow you to make any changes to the resources. |

### Microsoft.Purview (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Purview role 1 (Deprecated) | `8a3c2885-9b38-4fd2-9d99-91af537c1347` | data | Deprecated role. |
| Purview role 2 (Deprecated) | `200bba9e-f0c8-430f-892b-6f0794863803` | data | Deprecated role. |
| Purview role 3 (Deprecated) | `ff100721-1b9d-43d8-af52-42b69c1272db` | data | Deprecated role. |

### Microsoft.Quantum (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Quantum Workspace Data Contributor | `c1410b24-3e69-4857-8f86-4d0a2e603250` | manage + data | Create, read, and modify jobs and other Workspace data. |
| Quantum Workspace Data Reader | `27af9d98-85b7-4dad-bc1b-df53a7fc8877` | data | Read jobs and other Workspace data. |

### Microsoft.Quota (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| GroupQuota Reader | `d0f495dc-44ef-4140-aeb0-b89110e6a7c1` | manage | Read GroupQuota requests, get GroupQuota request status, and get groupQuotaLimits. |
| GroupQuota Request Operator | `e2217c0e-04bb-4724-9580-91cf9871bc01` | manage | Read and create GroupQuota requests, get GroupQuota request status, and get groupQuotaLimits. |
| Quota Request Operator | `0e5f05e5-9ab9-446b-b98d-1e2157c94125` | manage | Read and create quota requests, get quota request status, and create support tickets. |

### Microsoft.RecoveryServices (6)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Migrate Service Reader | `ba480ccd-6499-4709-b581-8f38bb215c63` | manage | Grants required access to the system assigned managed identity of Azure Migrate project resource. |
| Backup Operator | `00c29273-979b-4161-815c-10b084fb9324` | manage | Lets you manage backup services, except removal of backup, vault creation and giving access to others |
| Backup Reader | `a795c7a0-d4a2-40c1-ae25-d81f01202912` | manage | Can view backup services, but can't make changes |
| Site Recovery Contributor | `6670b86e-a3f7-4917-ac9b-5d6ab1be4567` | manage | Lets you manage Site Recovery service except vault creation and role assignment |
| Site Recovery Operator | `494ae006-db33-4328-bf46-533a6560a3ca` | manage | Lets you failover and failback but not perform other Site Recovery management operations |
| Site Recovery Reader | `dbaa88c4-0c30-4179-9fb3-46319faa6149` | manage | Lets you view Site Recovery status but not perform other management operations |

### Microsoft.Relationships (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Relationship Administrator | `b54df9c1-53dc-45cc-a86d-7a83cced2ed0` | manage | Role definition allowing read, write and delete access to all relationship types |
| Relationship Reader | `5eaf7b81-a48f-45ed-b6b4-c64bfe86d523` | read | Role definition allowing read access to all relationship types |
| Service Group Member Relationship Contributor | `05b1aaf9-00c9-477b-b0e8-2da660b78c51` | manage | Role definition allowing read, write and delete access to Service Group Member relationship types |

### Microsoft.Relay (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Relay Listener | `26e0b698-aa6d-4085-9386-aadae190014d` | data | Allows for listen access to Azure Relay resources. |
| Azure Relay Owner | `2787bf04-f1f5-4bfe-8383-c8a24483ee38` | manage + data | Allows for full access to Azure Relay resources. |
| Azure Relay Sender | `26baccc8-eea7-41f1-98f4-1762cc7f685d` | data | Allows for send access to Azure Relay resources. |

### Microsoft.ResourceConnector (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Resource Bridge Deployment Role | `7b1f81f9-4196-4058-8aae-762e593270df` | manage | Azure Resource Bridge Deployment Role |
| Azure Stack HCI Device Management Role | `865ae368-6a45-4bd1-8fbf-0d5151f56fc1` | manage | Microsoft.AzureStackHCI Device Management Role |

### Microsoft.ResourceNotifications (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Resource Notifications System Topics Subscriber | `0b962ed2-6d56-471c-bd5f-3477d83a7ba4` | manage | Lets you create system topics and event subscriptions on all system topics exposed currently and in the future by Azure Resource Notifications |

### Microsoft.SaaSHub (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| SaaS Hub Contributor | `e9b8712a-cbcf-4ea7-b0f7-e71b803401e6` | manage | SaaS Hub contributor can manage SaaS Hub resource |

### Microsoft.Scheduler (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Scheduler Job Collections Contributor | `188a0f2f-5c9e-469b-ae67-2aa5ce574b94` | manage | Lets you manage Scheduler job collections, but not access to them. |

### microsoft.scvmm (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Arc ScVmm Private Cloud User | `c0781e91-8102-4553-8951-97c6d4243cda` | manage | Azure Arc ScVmm Private Cloud User has permissions to use the ScVmm resources to deploy VMs. |
| Azure Arc ScVmm Private Clouds Onboarding | `6aac74c4-6311-40d2-bbdd-7d01e7c6e3a9` | manage | Azure Arc ScVmm Private Clouds Onboarding role has permissions to provision all the required resources for onboard and deboard vmm server instances to Azure. |

### Microsoft.Search (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure AI Administrator | `b78c5d69-af96-48a3-bf8d-a8b4d589de94` | manage | A Built-In Role that has all control plane permissions to work with Azure AI and its dependencies. |
| Search Index Data Contributor | `8ebe5a00-799e-43f5-93ac-243d3dce84a7` | data | Grants full access to Azure Cognitive Search index data. |
| Search Index Data Reader | `1407120a-92aa-4202-b7e9-c0e197c71c8f` | data | Grants read access to Azure Cognitive Search index data. |
| Search Service Contributor | `7ca78c08-252a-4471-8644-bb5ff32d4ba0` | manage | Lets you manage Search services, but not access to them. |

### Microsoft.SecretSyncController (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Secrets Store Extension Owner | `5c227a58-cff3-4b51-9fa3-51bdafb6ca55` | manage | Read, create and modify secretsync and secretproviderclass objects. Register and deregister the provider from the subscription. |

### Microsoft.Security (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Defender Azure Cosmos DB | `d2acaa63-2a62-4c01-998a-cdbe7a00d709` | manage | Microsoft Defender for Azure Cosmos DB role. Grant permissions for enablement. |
| Defender CSPM Storage Scanner Operator | `8480c0f0-4509-4229-9339-7c10018cb8c4` | manage, assigns roles | Lets you enable and configure Microsoft Defender CSPM's sensitive data discovery feature on your storage accounts. Includes an ABAC condition to limit role assignments. |
| Defender for Storage Scanner Operator | `0f641de8-0b88-4198-bdef-bd8b45ceba96` | manage, assigns roles | Lets you enable and configure Microsoft Defender for Storage's malware scanning and sensitive data discovery features on your storage accounts. Includes an ABAC condition to limit role assignments. |
| Defender for Storage Threat Protection | `a366d631-94bf-46bf-b4af-b38f28c80774` | manage | Microsoft Defender for Storage Threat Protection role - grants the permissions needed to enable/disable Defender for Storage Advanced Threat Protection at resource level. |
| Defender Settings Contributor | `7d0c0268-1199-449b-a52e-75c20879f46b` | manage | Grants Microsoft Defender for Cloud access to Defender Settings |
| Defender Storage Malware Operator | `971cce9f-2680-4357-9678-c947847a9425` | manage | Grants permissions for Microsoft Defender for Storage malware scanning operations including blob/file read, index tag updates, EventGrid management, and network bypass. |
| Security Assessment Contributor | `612c2aa1-cb24-443b-ac28-3ab7272de6f5` | manage | Lets you push assessments to Security Center |
| Security Reader | `39bc4728-0917-49c7-9d2c-d95423bc2eb4` | manage | Security Reader Role |

### Microsoft.SecurityDetonation (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Security Detonation Chamber Publisher | `352470b3-6a9c-4686-b503-35deb827e500` | data | Allowed to publish and modify platforms, workflows and toolsets to Security Detonation Chamber |
| Security Detonation Chamber Reader | `28241645-39f8-410b-ad48-87863e2951d5` | data | Allowed to query submission info and files from Security Detonation Chamber |
| Security Detonation Chamber Submission Manager | `a37b566d-3efa-4beb-a2f2-698963fa42ce` | data | Allowed to create and manage submissions to Security Detonation Chamber |
| Security Detonation Chamber Submitter | `0b555d9b-b4a7-4f43-b330-627f0e5be8f0` | data | Allowed to create submissions to Security Detonation Chamber |

### Microsoft.SecurityInsights (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Defender Unified RBAC Contributor and Responder | `625a1cea-653b-4a19-bd3a-df1d66ab6637` | manage | Defender Unified RBAC Contributor and Responder. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Defender Unified RBAC Responder | `1bacae94-6c0f-4d2d-8dfa-408d5a28e6ec` | manage | Defender Unified RBAC Responder. This role is managed and assigned automatically by the Defender Unified RBAC system. Manual assignment of this role is not recommended, as the Defender Unified RBAC system may modify or remove it at any time based on system requirements. |
| Microsoft Sentinel Business Applications Agent Operator | `c18f9900-27b8-47c7-a8f0-5b3b3d4c2bc2` | manage | List and update actions on a business applications system. This role is in preview and subject to change. |
| Microsoft Sentinel Responder | `3e150937-b8fe-4cfb-8069-0eaf05ecd056` | manage | Microsoft Sentinel Responder |

### Microsoft.ServiceBus (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Service Bus Data Owner | `090c5cfd-751d-490a-894a-3ce6f1109419` | manage + data | Allows for full access to Azure Service Bus resources. |
| Azure Service Bus Data Receiver | `4f6d3b9b-027b-4f4c-9142-0e5a2a2247e0` | data | Allows for receive access to Azure Service Bus resources. |
| Azure Service Bus Data Sender | `69a216fc-b8fb-44d8-bc22-1f3c2cd27a39` | data | Allows for send access to Azure Service Bus resources. |

### Microsoft.ServiceFabric (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Service Fabric Cluster Contributor | `b6efc156-f0da-4e90-a50a-8c000140b017` | manage | Manage your Service Fabric Cluster resources. Includes clusters, application types, application type versions, applications, and services. You will need additional permissions to deploy and manage the cluster's underlying resources such as virtual machine scale sets, storage accounts, networks, etc. |
| Service Fabric Managed Cluster Contributor | `83f80186-3729-438c-ad2d-39e94d718838` | manage | Deploy and manage your Service Fabric Managed Cluster resources. Includes managed clusters, node types, application types, application type versions, applications, and services. |

### Microsoft.ServiceLinker (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Service Connector Contributor | `db7003cd-07a9-490c-bfa5-23e40314f8d7` | manage | Can Manage Service Connector. |

### Microsoft.ServiceNetworking (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| AppGw for Containers Configuration Manager | `fbc52c3f-28ad-4303-a892-8a056630b8f1` | manage + data | Allows access and configuration updates to Application Gateway for Containers resource. |

### Microsoft.ServicesHub (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Services Hub Operator | `82200a5b-e217-47a5-b665-6d8765ee745b` | manage | Services Hub Operator allows you to perform all read, write, and deletion operations related to Services Hub Connectors. |
| Services Hub User | `4417a88f-3e58-4cf2-a4e9-112cf414254c` | manage | Services Hub User allows you to perform all read, write, and deletion operations related to Services Hub Connectors except create/delete connector and managing law. |

### Microsoft.SignalRService (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| SignalR AccessKey Reader | `04165923-9d83-45d5-8227-78b77b0a687e` | manage | Read SignalR Service Access Keys |
| SignalR App Server | `420fcaa2-552c-430f-98ca-3264be4806c7` | data | Lets your app server access SignalR Service with AAD auth options. |
| SignalR REST API Owner | `fd53cd77-2268-407a-8f46-7e7863d0f521` | data | Full access to Azure SignalR Service REST APIs |
| SignalR REST API Reader | `ddde6b66-c0df-4114-a159-3618637b3035` | data | Read-only access to Azure SignalR Service REST APIs |
| SignalR Service Owner | `7e4f1700-ea5a-4f59-8f37-079cfe29dce3` | data | Full access to Azure SignalR Service REST APIs |
| SignalR/Web PubSub Contributor | `8cf5e20a-e4b2-4e9d-b3a1-5ceb692c2761` | manage | Create, Read, Update, and Delete SignalR service resources |
| Web PubSub Service Owner | `12cf5a90-567b-43ae-8102-96cf46c7d9b4` | data | Full access to Azure Web PubSub Service REST APIs |
| Web PubSub Service Reader | `bfb1c7d2-fb1a-466b-b2ba-aee63b92deaf` | data | Read-only access to Azure Web PubSub Service REST APIs |

### Microsoft.SoftwarePlan (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Procurement Contributor | `be1a1ac2-09d3-4261-9e57-a73a6e227f53` | manage | Lets you manage the procurement of products and services. |
| Procurement Contributor with Resource Group Permissions | `469a0cf0-3794-4627-838e-39d04f27b306` | manage | Manage procurement of products and services, and create, update, and delete resource groups. |

### Microsoft.Solutions (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Managed Application Contributor Role | `641177b8-a67a-45b9-a033-47bc880bb21e` | manage | Allows for creating managed application resources. |
| Managed Application Operator Role | `c7393b34-138c-406f-901b-d8cf2b17e6ae` | manage | Lets you read and perform actions on Managed Application resources |
| Managed Application Publisher Operator | `b9331d33-8a36-4f8c-b097-4f54124fdb44` | manage | Allows the publisher to read resources in the managed resource group for Managed Application and request JIT access for additional operations. This role is only used by the Managed Application service to provide access to publishers. |

### Microsoft.Sovereign (5)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Landing Zone Account Owner | `bf2b6809-e9a5-4aea-a6e1-40a9dc8c43a7` | manage | Microsoft.Sovereign Landing Zone Account Owner allowing to review and modify Landing Zone Account, Landing Zone Configurations, as well as reading and adding Landing Zone Registrations. Also enables read-access to policies and management groups for enabling the full user experience of the Sovereign Services RP in the Azure Portal (as otherwise some elements might not be accessible to end users). |
| Landing Zone Account Reader | `2718b1f7-eb07-424e-8868-0137541392a1` | read | Microsoft.Sovereign Landing Zone Account Reader allowing to read Landing Zone Account, Landing Zone Configurations and Landing Zone Registrations. Also enables read-access to policies and management groups for enabling the full user experience of the Sovereign Services RP in the Azure Portal (as otherwise some elements might not be accessible to end users). |
| Landing Zone Management Owner | `38863829-c2a4-4f8d-b1d2-2e325973ebc7` | manage | Microsoft.Sovereign Landing Zone Management Owner allowing to review and modify Landing Zone Configurations as well as reading and adding Landing Zone Registrations. Also enables read-access to policies and management groups for enabling the full user experience of the Sovereign Services RP in the Azure Portal (as otherwise some elements might not be accessible to end users). |
| Landing Zone Management Reader | `8fe6e843-6d9e-417b-9073-106b048f50bb` | read | Microsoft.Sovereign Landing Zone Management Reader allowing to review Landing Zone Configurations and corresponding Registrations without the ability to modify. Also enables read-access to policies and management groups for enabling the full user experience of the Sovereign Services RP in the Azure Portal (as otherwise some elements might not be accessible to end users). |
| Transparency Logs Owner | `8ad4d0ee-9bfb-49e8-93fc-01abb8db6240` | manage | Grants full access to manage Transparency Log resources. |

### Microsoft.Sql (4)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Defender Azure SQL Databases | `eef9d654-743f-4e2c-ad0f-9ed243177663` | manage | Microsoft Defender for Azure SQL Databases role. Grant permissions for enablement. |
| SQL DB Contributor | `9b7fa17d-e63e-47b0-bb0a-15c516ac86ec` | manage | Lets you manage SQL databases, but not access to them. Also, you can't manage their security-related policies or their parent SQL servers. |
| SQL Security Manager | `056cd41c-7e88-42e1-933e-88ba6a50c9c3` | manage | Lets you manage the security-related policies of SQL servers and databases, but not access to them. |
| SQL Server Contributor | `6d8ee4ec-f05a-4a1d-8b00-a9b17e38b437` | manage | Lets you manage SQL servers and databases, but not access to them, and not their security -related policies. |

### Microsoft.StandbyPool (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Standby Container Group Pool Contributor | `39fcb0de-8844-4706-b050-c28ddbe3ff83` | manage | Allows users to manage standby container group pool resources. |

### Microsoft.Storage (38)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| App Compliance Automation Administrator | `0f37683f-2463-46b6-9ce7-9b788b988ba2` | manage | Allows managing App Compliance Automation tool for Microsoft 365 |
| Azure Red Hat OpenShift Image Registry Operator | `8b32b316-c2f5-4ddf-b05b-83dacd2d08b5` | manage + data | Enables permissions for the operator to manage a singleton instance of the OpenShift image registry. It manages all configuration of the registry, including creating storage. |
| CosmosDB Fleet Analytics Storage Data Writer | `bf41e52e-617f-4981-8b7a-47431bd4e011` | manage + data | Write telemetry data from the Fleet Analytics Synapse workspace to customer-provided storage accounts or Fabric Lakehouses. |
| Defender for Storage Data Scanner | `1e7ca9b1-60d1-4db8-a914-f2ca1ff27c40` | data | Grants access to read blobs and update index tags. This role is used by the data scanner of Defender for Storage. |
| Defender Sensitive Data Discovery | `0b6ca2e8-2cdc-4bd6-b896-aa3d8c21fc35` | manage + data | Grants permissions for Microsoft Defender for Cloud Sensitive Data Discovery plan features |
| Defender Storage Automated Malware Remediation | `c6c9b2d8-9a5e-4122-85e1-81612a046ab2` | manage + data | Grants additional permissions for Microsoft Defender for Storage automated remediation operations including soft-delete management and blob deletion. |
| Defender Storage Malware Data Scanner | `cd50fd1f-0421-46f2-8cce-afc587dbcc77` | data | Grants data plane permissions for Microsoft Defender for Storage scanning operations — blob/file read, index tag updates. |
| Reader and Data Access | `c12c1c16-33a1-487b-954d-41c89c60f349` | manage | Lets you view everything but will not let you delete or create a storage account or contained resource. It will also allow read/write access to all data contained in a storage account via access to storage account keys. |
| Storage Account Backup Contributor | `e5e2a7ff-d759-4cd2-bb51-3152d37e2eb1` | manage | Lets you perform backup and restore operations using Azure Backup on the storage account. |
| Storage Account Encryption Scope Contributor Role | `a316ed6d-1efe-48ac-ac08-f7995a9c26fb` | manage | Allows management of Encryption Scopes on a Storage Account |
| Storage Account Key Operator Service Role | `81a9662b-bebf-436f-a333-f67b29880f12` | manage | Storage Account Key Operators are allowed to list and regenerate keys on Storage Accounts |
| Storage Actions Blob Data Operator | `4bad4d9e-2a13-4888-94bb-c8432f6f3040` | manage + data | Used by the Storage Actions - Storage Task to list & perform operations on the Storage Account blobs |
| Storage Actions Task Assignment Contributor | `77789c21-1643-48a2-8f27-47f858540b51` | manage, assigns roles | Used by the Storage Actions assigner to create a Task Assignment on their target Storage Account, with RBAC privileges for Managed Identity |
| Storage Blob Data Contributor | `ba92f5b4-2d11-453d-a403-e96b0029c9fe` | manage + data | Allows for read, write and delete access to Azure Storage blob containers and data |
| Storage Blob Data Owner | `b7e6dc6d-f1e8-4753-8033-0f276bb0955b` | manage + data | Allows for full access to Azure Storage blob containers and data, including assigning POSIX access control. |
| Storage Blob Data Reader | `2a2b9908-6ea1-4ae2-8e65-a410df84e7d1` | manage + data | Allows for read access to Azure Storage blob containers and data |
| Storage Blob Delegator | `db58b8e5-c6ad-4a2a-8342-4190687cbf4a` | manage | Allows for generation of a user delegation key which can be used to sign SAS tokens |
| Storage Connector Contributor | `9d819e60-1b9f-4871-b492-4e6cdee0b50a` | manage + data | Allows creating and managing storage connectors to access remote data sources in-place in a storage account. This role is in preview and subject to change. |
| Storage DataShare Contributor | `35c49d44-ccc1-4b18-8267-cfb3bacdd396` | manage + data | Allows creating and managing storage dataShares to share data from storage accounts in-place. This role is in preview and subject to change. |
| Storage File Backup Contributor | `c8a487a2-c85b-4487-83a1-9f04cde10293` | manage + data | Lets you perform file share backup operations using Azure Backup on the storage account |
| Storage File Data Privileged Contributor | `69566ab7-960f-475b-8e7c-b3118f30c6bd` | data | Customer has read, write, delete and modify NTFS permission access on Azure Storage file shares. |
| Storage File Data Privileged Reader | `b8eda974-7b85-4f76-af95-65846b26df6d` | data | Customer has read access on Azure Storage file shares. |
| Storage File Data SMB Admin | `bbf004e3-0e4b-4f86-ae4f-1f8fb47b357b` | data | Allows for admin access equivalent to storage account key for end users over SMB. |
| Storage File Data SMB MI Admin | `a235d3ee-5935-4cfb-8cc5-a3303ad5995e` | data | Allows for admin-level access for managed identities on files/directories in Azure file shares. |
| Storage File Data SMB Share Contributor | `0c867c2a-1d8c-454a-a3db-ab2ea1bdc8bb` | data | Allows for read, write, and delete access in Azure Storage file shares over SMB |
| Storage File Data SMB Share Elevated Contributor | `a7264617-510b-434b-a828-9731dc254ea7` | data | Allows for read, write, delete and modify NTFS permission access in Azure Storage file shares over SMB |
| Storage File Data SMB Share Reader | `aba4ae5f-2193-4029-9191-0cb91df5e314` | data | Allows for read access to Azure File Share over SMB |
| Storage File Data SMB Take Ownership | `5d9bac3f-34b2-432f-bde5-78aa8e73ce6b` | data | Allows end user to assume ownership of a file/directory |
| Storage File Delegator | `765a04e0-5de8-4bb2-9bf6-b2a30bc03e91` | manage | Allows for generation of a user delegation key, which can then be used to create a shared access signature for a file or Azure file share that is signed with Entra ID credentials. |
| Storage File Restore Contributor | `e7a9e73d-4397-41f2-a282-af8b65aaa2dc` | data | Lets you perform file share restore operations using Azure Backup on the storage account |
| Storage Queue Data Contributor | `974c5e8b-45b9-4653-ba55-5f855dd0fb88` | manage + data | Allows for read, write, and delete access to Azure Storage queues and queue messages |
| Storage Queue Data Message Processor | `8a0f0c08-91a1-4084-bc3d-661d67233fed` | data | Allows for peek, receive, and delete access to Azure Storage queue messages |
| Storage Queue Data Message Sender | `c6a89b2d-59bc-44d0-9896-0f6e12d7b80a` | data | Allows for sending of Azure Storage queue messages |
| Storage Queue Data Reader | `19e7f393-937e-4f77-808e-94535e297925` | data | Allows for read access to Azure Storage queues and queue messages |
| Storage Queue Delegator | `7ee386e9-84f0-448e-80a6-f185f6533131` | manage | Allows for generation of a user delegation key, which can then be used to create a shared access signature for an Azure Storage queue that is signed with Entra ID credentials. |
| Storage Table Data Contributor | `0a9a7e1f-b9d0-4cc4-a60d-0319b160aaa3` | manage + data | Allows for read, write and delete access to Azure Storage tables and entities |
| Storage Table Data Reader | `76199698-9eea-4c19-bc75-cec21354c6b6` | data | Allows for read access to Azure Storage tables and entities |
| Storage Table Delegator | `965033a5-c8eb-4f35-b82f-fef460a3606d` | manage | Allows for generation of a user delegation key, which can then be used to create a shared access signature for an Azure Storage table that is signed with Entra ID credentials. |

### Microsoft.StorageActions (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Storage Actions Contributor | `bd8acdb0-202c-4493-a7fe-ef98eefbfbc4` | manage | Used by the Storage Actions author to create, read, update, and delete Storage Actions |

### Microsoft.StorageSync (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure File Sync Administrator | `92b92042-07d9-4307-87f7-36a593fc5850` | manage, assigns roles | Provides full access to manage all Azure File Sync (Storage Sync Service) resources. |
| Azure File Sync Reader | `754c1a27-40dc-4708-8ad4-2bffdeee09e8` | read | Provides read access to Azure File Sync service (Storage Sync Service). |

### Microsoft.StreamAnalytics (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Stream Analytics Contributor | `6e0c8711-85a0-4490-8365-8ec13c4560b4` | manage | Contributor access to Clusters and Streaming Jobs |
| Stream Analytics Query Tester | `1ec5b3c1-b17e-4e25-8312-2acb3c3c5abf` | manage | Lets you perform query testing without creating a stream analytics job first |
| Stream Analytics Reader | `1dfc38e8-6ce7-447f-807c-029c65262c5f` | manage | Read-only access to Clusters and Streaming Jobs |

### Microsoft.SupercomputerInfrastructure (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Supercomputer Infrastructure Contributor | `68899692-f960-4247-af28-82f55b357997` | manage | Lets you manage Supercomputer Infrastructure resources, but not access to them. |

### Microsoft.TestBase (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Test Base Reader | `15e0f5a1-3450-4248-8e25-e2afe88a9e85` | manage | Let you view and download packages and test results. |

### Microsoft.ToolchainOrchestrator (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| ToolchainOrchestrator Admin Role | `2ccf8795-8983-4912-8036-1c45212c95e8` | manage | Grant full access to manage all Toolchain orchestrator resources. |
| ToolchainOrchestrator Viewer Role | `c5826735-177b-4a0d-a9a3-d0e4b4bda107` | manage | Grant access to view all Toolchain orchestrator resources. |

### Microsoft.UsageBilling (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Azure Usage Billing Data Sender | `f0310ce6-e953-4cf8-b892-fb1c87eaf7f6` | data | Azure Usage Billing shared BuiltIn role to be used for all Customer Account Authentication |
| Usage Billing Contributor | `33cdeeac-0940-4f85-9317-7e2432c17289` | manage | Contributor access to Accounts |

### Microsoft.VideoIndexer (2)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Video Indexer Account Contributor | `3f99eaab-6f59-4877-adf5-1cacd22e20b0` | manage | Can manage Video Indexer Account resources and generate access tokens for data plane operations. |
| Video Indexer Restricted Viewer | `a2c4a527-7dc0-4ee3-897b-403ade70fafb` | manage | Has access to view and search through all video's insights and transcription in the Video Indexer portal. No access to model customization, embedding of widget, downloading videos, or sharing the account. |

### Microsoft.Web (12)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| App Service Environment Contributor | `8ea85a25-eb16-4e29-ab4d-6f2a26c711a2` | manage | Manage App Service Environments but not the App Service Plans or Websites that it hosts. |
| Connector Namespace Contributor | `e7560e73-ee25-4ed7-94f9-666cca24b501` | manage | You can manage all aspects of a Connector Namespace and its sub-resources. You can't change access or ownership. |
| Connector Namespace Developer | `93ef01d8-7600-4956-9f82-b924cb66bfc6` | manage | You can create and manage connections, custom connectors, MCP server configurations, and trigger configurations within an existing Connector Namespace. You can't create, modify, or delete the Connector Namespace itself. |
| Connector Namespace Reader | `5d0402fa-1042-4603-9e01-7fea218a05af` | read | You have read-only access to all resources in a Connector Namespace and its sub-resources, including their configurations. |
| Defender Serverless Scanner | `68ac31b4-936a-4046-a6d2-ba6f8a757bf6` | manage | Grants access to Serverless resources and thier connections |
| Logic App Contributor | `87a39d53-fc1b-424a-814c-f7e04687dc9e` | manage | Lets you manage logic app, but not access to them. |
| Logic Apps Standard Contributor | `ad710c24-b039-4e85-a019-deb4a06e8570` | manage | You can manage all aspects of a Standard logic app and workflows. You can't change access or ownership. |
| Logic Apps Standard Developer | `523776ba-4eb2-4600-a3c8-f2dc93da4bdb` | manage | You can create and edit workflows, connections, and settings for a Standard logic app. You can't make changes outside the workflow scope. |
| Logic Apps Standard Operator | `b70c96e9-66fe-4c09-b6e7-c98e69c98555` | manage | You can enable and disable the logic app, resubmit workflow runs, as well as create connections. You can't edit workflows or settings. |
| Logic Apps Standard Reader | `4accf36b-2c05-432f-91c8-5c532dff4c73` | manage | You have read-only access to all resources in a Standard logic app and workflows, including the workflow runs and their history. |
| Web Plan Contributor | `2cc479cb-7b4d-49a8-b449-8c00fd0f0a4b` | manage | Lets you manage the web plans for websites, but not access to them. |
| Website Contributor | `de139f84-1756-47ae-9be6-808fbbe84772` | manage | Lets you manage websites (not web plans), but not access to them. |

### Microsoft.WeightsAndBiases (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft.WeightsAndBiases Contributor Role | `246fffca-69ee-4945-bbf1-2a867dce4fda` | manage | Provides access to all Microsoft.WeightsAndBiases related operations |

### Microsoft.Windows365 (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Microsoft.Windows365.CloudPcDelegatedMsis Writer User | `21bffb94-04c0-4ed0-b676-68bb926e832b` | manage | Built in role to perform Write operations on CloudPcDelegatedMsis resources. |

### Microsoft.WorkloadBuilder (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| WorkloadBuilder Migration Agent Role | `d17ce0a2-0697-43bc-aac5-9113337ab61c` | manage | WorkloadBuilder Migration Agent Role. |

### MongoDB.Atlas (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| MongoDB Atlas Contributor | `045b6ee5-0c68-42c4-9be0-7389794309f5` | manage | Provides access to MongoDB.Atlas Control Plane Operations |

### NewRelic.APM (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| New Relic APM Account Contributor | `5d28c62d-5b37-4476-8438-e587778df237` | manage | Lets you manage New Relic Application Performance Management accounts and applications, but not access to them. |

### NewRelic.Observability (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr Newrelic Contributor | `a60da355-bdec-443f-8d42-a03f0422f04d` | manage | Provides access to Newrelic Control Plane Operations |

### NGINX.NGINXPLUS (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| NginxPlus Contributor service role | `61aed14c-6c9a-4ed5-aa44-49fc5e96a167` | manage | Provides access to all Nginx.NginxPlus Control Plane operations |

### Oracle.Database (8)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Oracle Database DbSystems Administrator | `63342533-d951-495d-a3c3-a459aa02362b` | manage | Grants full access to manage DbSystems resources |
| Oracle Subscriptions Manager Built-in Role | `4caf51ec-f9f5-413f-8a94-b9f5fddba66b` | manage | Grants full access to manage all Oracle Subscriptions resources |
| Oracle.Database Autonomous Database Administrator | `59c05558-2358-462d-ba19-afbd7118936d` | manage | Grants full access to manage all Autonomous Database resources |
| Oracle.Database Exadata Infrastructure Administrator Built-in Role | `4cfdd23b-aece-4fd1-b614-ad3a06c53453` | manage | Grants full access to manage all Exadata Infrastructure resources |
| Oracle.Database Exascale Storage Vault Administrator | `a00ed373-f085-4b75-a950-53eacdc52ac0` | manage | Grants full access to manage Exascale Storage Vaults |
| Oracle.Database Exascale VmCluster Administrator | `0869d06d-e3d1-4472-8764-1bb71b2bdaf7` | manage | Grants full access to manage Exascale VmClusters |
| Oracle.Database Reader Built-in Role | `d623d097-b882-4e1e-a26f-ac60e31065a1` | manage | Grants read access to all Oracle.Database resources |
| Oracle.Database VmCluster Administrator Built-in Role | `e9ce8739-6fa2-4123-a0a2-0ef41a67806f` | manage | Grants full access to manage all VmCluster resources |

### PaloAltoNetworks.Cloudngfw (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| LocalRulestacksAdministrator role | `bfc3b73d-c6ff-45eb-9a5f-40298295bf20` | manage | Allows users to create, modify, describe, or delete Rulestacks. |

### Pinecone.VectorDb (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Pinecone.VectorDb Contributor Role | `dd799a69-ffc8-4aa8-9701-b51f686857d9` | manage | Provides access to all Pinecone.VectorDb related operations |

### PureStorage.Block (3)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| Liftr PureStorage Owner role | `85546f1f-f28b-4cb3-b852-73e422a96897` | manage | Provides access to all PureStorage related operations |
| Pure Storage Cloud VM Volume Group Mount Reader | `a2425b74-61f3-4bff-97cb-d0e3bc906777` | manage | A special role for mount operation (e.g VM extension) only - enables to read connection endpoints. |
| Pure Storage Cloud VM Volume Group Owner | `c9ba051b-aad6-42fd-92dc-e48780abee75` | manage | To manage anything within the volume group resource. |

### successbricks.cleardb (1)

| Role | Id | Kind | Azure description |
|---|---|---|---|
| ClearDB MySQL DB Contributor | `9106cda0-8a86-4e81-b686-29a22c54effe` | manage | Lets you manage ClearDB MySQL databases, but not access to them. |

## Sources

- Microsoft Learn, Azure built-in roles: https://learn.microsoft.com/azure/role-based-access-control/built-in-roles
- Microsoft Learn, Understand Azure role definitions: https://learn.microsoft.com/azure/role-based-access-control/role-definitions
- Microsoft Learn, Role Definitions - List (REST): https://learn.microsoft.com/rest/api/authorization/role-definitions/list
- Microsoft Learn, Delegate Azure role assignment management using conditions: https://learn.microsoft.com/azure/role-based-access-control/delegate-role-assignments-overview
- floci-az: https://github.com/floci-io/floci-az
