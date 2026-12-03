package ghsetup.gh

/** The bundled gh can't be found or doesn't support this platform. Exit 2. */
class GhNotFoundException(message: String) : RuntimeException(message)
