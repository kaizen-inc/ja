package ghsetup.areas

/** Every area, in apply order. */
object Areas {
    fun all(): List<Area> = listOf(
        OrgSettingsArea(),
        TeamsArea(),
        SecretsArea.org(),
        VariablesArea.org(),
        BranchesArea(),
        RepoSettingsArea(),
        BranchProtectionArea(),
        LabelsArea(),
        ActionsArea(),
        SecretsArea.repo(),
        VariablesArea.repo(),
        SecurityArea(),
        PagesArea(),
    )
}
