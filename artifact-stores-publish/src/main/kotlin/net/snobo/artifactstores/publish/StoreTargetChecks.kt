package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.StoreFieldNames

/** Shared formatting of the store credential keys in messages. */
internal fun StoreTarget.credentialProperty(field: String): String = "artifactStore.$name.$field"

internal fun StoreTarget.credentialEnvironment(field: String): String =
    StoreFieldNames(name).environmentPrefix +
        ArtifactStoreNames.environmentSuffix(field)

internal fun StoreTarget.missingCredentialsMessage(): String =
    when (auth) {
        "BASIC" -> {
            buildString {
                append("Store '")
                    .append(name)
                    .append("' (")
                    .append(type.lowercase())
                    .append(") has no credentials. ")
                append("Set '").append(credentialProperty("username")).append("' and '")
                append(credentialProperty("password")).append("', or the write-token overrides '")
                append(credentialProperty("publishUsername")).append("' and '")
                append(credentialProperty("publishPassword")).append("'. Environment variables: ")
                append(credentialEnvironment("username")).append(" / ").append(credentialEnvironment("password"))
                append(".")
            }
        }

        "HEADER" -> {
            buildString {
                append("Store '").append(name).append("' (").append(type.lowercase())
                append(") uses header auth but has no header credentials. Set '")
                append(credentialProperty("headerName")).append("' and '")
                append(credentialProperty("headerValue")).append("', or the write-token overrides '")
                append(credentialProperty("publishHeaderName")).append("' and '")
                append(credentialProperty("publishHeaderValue")).append("'. Environment variables: ")
                append(credentialEnvironment("headerName")).append(" / ")
                append(credentialEnvironment("headerValue")).append(".")
            }
        }

        else -> {
            ""
        }
    }
