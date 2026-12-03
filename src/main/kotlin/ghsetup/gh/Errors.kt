package ghsetup.gh

/** The bundled gh can't be found or doesn't support this platform. Exit 2. */
class GhNotFoundException(message: String) : RuntimeException(message)

/** A gh api call failed. [status] is the HTTP status when gh reported one. */
class GhApiException(val status: Int?, message: String) : RuntimeException(message)

/** The gh token lacks scopes the requested areas need. Exit 3. */
class ScopeException(val missing: Set<String>) :
    RuntimeException("Missing token scopes: ${missing.sorted().joinToString(", ")}")

/** A local git command failed. Exit 2. */
class GitException(message: String) : RuntimeException(message)
