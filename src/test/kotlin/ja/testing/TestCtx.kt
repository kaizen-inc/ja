package ja.testing

import ja.areas.AreaContext
import ja.areas.OrgInfo
import ja.areas.RepoInfo
import ja.gh.GhClient
import kotlin.io.path.Path

object TestCtx {
    fun repo(
        private: Boolean = false, plan: String = "free", defaultBranch: String? = "main", empty: Boolean = false,
        gh: GhClient = GhClient(Path("gh"), FakeExecutor.failing()), targetDefault: String? = null,
    ) = AreaContext(gh, OrgInfo("acme", plan), RepoInfo("acme", "api", private, false, defaultBranch, empty, "R_node"), targetDefault)

    fun org(plan: String = "free", gh: GhClient = GhClient(Path("gh"), FakeExecutor.failing())) =
        AreaContext(gh, OrgInfo("acme", plan), null)
}
