import { lazy } from "react";
import { Navigate, Route, Routes, useNavigate } from "react-router-dom";

import { ChatPage } from "../features/assistant/ui/ChatPage";
import { ProtectedRoute } from "../features/auth/ui/ProtectedRoute";
import { ConnectorsPage } from "../features/connectors/ui/ConnectorsPage";
import { VerifyEmailPage } from "../features/auth/emailVerification/VerifyEmailPage";
import { ForgotPasswordPage } from "../features/auth/passwordReset/ForgotPasswordPage";
import { ResetPasswordPage } from "../features/auth/passwordReset/ResetPasswordPage";
import { ConnectorCompletionPage } from "../features/connectors/ui/ConnectorCompletionPage";
import { PublicOnlyRoute } from "../features/auth/ui/PublicOnlyRoute";
import { LoginPage } from "../features/auth/ui/LoginPage";
import { ConnectMcpPage } from "../features/mcpConnect/ui/ConnectMcpPage";
import { MfaVerifyPage } from "../features/auth/ui/MfaVerifyPage";
import { OAuthCallbackPage } from "../features/auth/ui/OAuthCallbackPage";
import { RegisterPage } from "../features/auth/ui/RegisterPage";
import { PipelineDetailPage } from "../features/pipelines/ui/PipelineDetailPage";
import { PipelinesPage } from "../features/pipelines/ui/PipelinesPage";
import { SettingsPage } from "../features/settings/ui/SettingsPage";
import { SourceDetailPage } from "../features/sources/ui/SourceDetailPage";
import { SourcesPage } from "../features/sources/ui/SourcesPage";
import { PatchSetReviewPage } from "../features/patchSets/ui/PatchSetReviewPage";
import { DashboardRoute } from "../features/dashboards/ui/DashboardRoute";
import { PublicDashboardViewerPage } from "../features/dashboards/ui/PublicDashboardViewerPage";
import { HomePage } from "../features/home/ui/HomePage";
import { EmptyState } from "../shared/ui/EmptyState";
import { RouteSuspense } from "../shared/ui/SuspenseFallback";
import { OwnerOnly } from "../features/adminUsage/ui/OwnerOnly";
import { AppShell } from "./App";
import { Compass } from "lucide-react";
import { IS_DEV } from "../config/env";

// HEL-512 — reached only from NL-authoring's "review proposal" hand-off, not on the critical
// path of any other route; loaded via a dynamic `import()` so its module graph doesn't ship on
// every other route's initial navigation. `ProposalReviewPage` is a named export (not default),
// so `React.lazy` — which requires a promise resolving to a `{ default }` shape — needs this
// adapter.
const ProposalReviewPage = lazy(() =>
  import("../features/dashboards/ui/ProposalReviewPage").then((m) => ({
    default: m.ProposalReviewPage,
  })),
);

// HEL-739 — same rationale as `ProposalReviewPage` above: reached only from `ProposalHandoff`'s
// "Review proposal" hand-off, not on any other route's critical path.
const PipelineProposalReviewPage = lazy(() =>
  import("../features/pipelines/ui/proposalReview/PipelineProposalReviewPage").then((m) => ({
    default: m.PipelineProposalReviewPage,
  })),
);
const CombinedProposalReviewPage = lazy(() =>
  import("../features/proposals/ui/CombinedProposalReviewPage").then((m) => ({
    default: m.CombinedProposalReviewPage,
  })),
);

// HEL-1211 — owner-only, reached from one nav entry only owners see; lazy so the page (and its
// chart wiring) isn't on any other route's critical path.
const AdminUsagePage = lazy(() =>
  import("../features/adminUsage/ui/AdminUsagePage").then((m) => ({ default: m.AdminUsagePage })),
);

/** Rendered for any route that doesn't match a real page — including while
 * unauthenticated, so it never depends on `AppShell`/auth context (design.md
 * D-shell). Replaces the previous silent redirect to app home
 * (F-188): a genuinely unknown URL now says so instead of pretending nothing
 * happened. */
function NotFoundPage() {
  const navigate = useNavigate();
  return (
    <div className="app-not-found">
      <EmptyState
        icon={<Compass />}
        title="Page not found"
        description="That page doesn't exist or may have moved."
        cta={{ label: "Back to dashboards", onClick: () => navigate("/dashboards") }}
      />
    </div>
  );
}

/** The app's entire route table, split out of `App.tsx` (HEL-724) — a clean
 * boundary between routing and shell chrome. `App()` renders this directly;
 * `AppShell` (still in `App.tsx`) is the layout route every protected page
 * renders inside. */
export function AppRoutes() {
  return (
    <Routes>
      {/* HEL-1562: `/` is the static landing page on the server; this only catches an in-app
          navigation (or old router state) to `/`, which means "app home". */}
      <Route path="/" element={<Navigate to="/home" replace />} />

      {/* Public-only routes (redirect to /home when already authenticated) */}
      <Route element={<PublicOnlyRoute />}>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/login/verify" element={<MfaVerifyPage />} />
        <Route path="/register" element={<RegisterPage />} />
      </Route>

      {/* Public route: OAuth callback - must be outside ProtectedRoute and PublicOnlyRoute */}
      <Route path="/auth/callback" element={<OAuthCallbackPage />} />

      {/* HEL-590 CR1: public share-link viewer -- must be outside ProtectedRoute so an
          unauthenticated recipient of a share link doesn't get redirected to /login. Path shape
          matches the public API route (`/api/dashboards/:id/panels`) so `buildShareUrl` in
          DashboardShareDialog.tsx composes a URL that resolves here. */}
      <Route path="/dashboards/:dashboardId/panels" element={<PublicDashboardViewerPage />} />

      {/* HEL-955 design.md D8: pending-Connector completion -- must be outside ProtectedRoute
          so the out-of-band human handed this link (who is not, and need not be, logged in)
          doesn't get redirected to /login. */}
      <Route path="/connectors/complete" element={<ConnectorCompletionPage />} />

      {/* HEL-1715: the verification-link page -- outside ProtectedRoute, since the person opening the link may be
          signed out or on another device. */}
      <Route path="/verify-email" element={<VerifyEmailPage />} />

      {/* HEL-1716: password reset -- outside ProtectedRoute and PublicOnlyRoute: the person has no session (that is the
          point), or may still hold one for another account. */}
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />

      {/* Protected routes (redirect to /login when unauthenticated) */}
      <Route element={<ProtectedRoute />}>
        {/* HEL-1709: MCP connector consent. Outside AppShell on purpose: a minimal card, no app
            chrome to click through, in the sign-in layout. */}
        <Route path="/connect/mcp" element={<ConnectMcpPage />} />
        <Route element={<AppShell />}>
          <Route path="/home" element={<HomePage />} />
          {/* HEL-1578: the dashboard view (the selected dashboard) moved here from `/home`. */}
          {/* HEL-2185: the same element type as `/dashboards/:id` on purpose, so the bare-URL redirect does not remount the grid. */}
          <Route path="/dashboards" element={<DashboardRoute />} />
          {/* HEL-1209: the first-run landing URL; the public viewer is the longer
              `/dashboards/:id/panels`, registered above outside ProtectedRoute. */}
          <Route path="/dashboards/:id" element={<DashboardRoute />} />
          <Route path="/sources" element={<SourcesPage />} />
          <Route path="/sources/:id" element={<SourceDetailPage />} />
          <Route path="/pipelines" element={<PipelinesPage />} />
          <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
          <Route path="/connectors" element={<ConnectorsPage />} />
          <Route path="/chat" element={<ChatPage />} />
          <Route path="/settings" element={<SettingsPage />} />
          {/* HEL-1211: non-owners get the not-found page (the server's 403 is the real gate). */}
          <Route
            path="/admin/usage"
            element={
              <OwnerOnly fallback={<NotFoundPage />}>
                <RouteSuspense key="AdminUsagePage">
                  <AdminUsagePage />
                </RouteSuspense>
              </OwnerOnly>
            }
          />
          {/* HEL-2043 D10: the demo-fixture review screen is DEV-only (hel1584's motion spec runs the dev build); a
              dashboard proposal is reviewed in the assistant conversation. */}
          {IS_DEV && (
            <Route
              path="/proposals/review"
              element={
                <RouteSuspense key="ProposalReviewPage">
                  <ProposalReviewPage />
                </RouteSuspense>
              }
            />
          )}
          <Route path="/patch-sets/review" element={<PatchSetReviewPage />} />
          <Route
            path="/pipeline-proposals/review"
            element={
              <RouteSuspense key="PipelineProposalReviewPage">
                <PipelineProposalReviewPage />
              </RouteSuspense>
            }
          />
          <Route
            path="/combined-proposals/review"
            element={
              <RouteSuspense key="CombinedProposalReviewPage">
                <CombinedProposalReviewPage />
              </RouteSuspense>
            }
          />
        </Route>
      </Route>

      {/* Fallback — F-188: a real "not found" page instead of a silent redirect. */}
      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}
