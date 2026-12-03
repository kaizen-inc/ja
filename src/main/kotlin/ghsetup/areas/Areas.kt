package ghsetup.areas

/** Every area, in apply order. */
object Areas {
    fun all(): List<Area> = listOf(
        OrgSettingsArea(),
        BranchesArea(),
        RepoSettingsArea(),
        BranchProtectionArea(),
        LabelsArea(),
        ActionsArea(),
        SecurityArea(),
    )
}
