import React, { useState, useEffect } from 'react';
import {
  Shield,
  KeyRound,
  LogIn,
  Globe,
  Key,
  CheckCircle2,
  AlertCircle,
  Sparkles,
  ArrowRight,
  Lock,
  User,
  Layers,
  Server,
  Cpu,
  RefreshCw,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { AuthProviderInfo } from '../api/types';
import { UserProfile } from '../api/agents';

interface LoginViewProps {
  onLoginSuccess: (user: UserProfile) => void;
  tenantId?: string;
}

interface RolePreset {
  role: 'admin' | 'write' | 'execute' | 'read';
  username: string;
  password: string;
  label: string;
  roleBadge: string;
  desc: string;
  permissions: string[];
  color: string;
  badgeBg: string;
}

const PRESET_ROLES: RolePreset[] = [
  {
    role: 'admin',
    username: 'admin',
    password: 'admin123',
    label: 'System Administrator',
    roleBadge: 'Admin / Superuser',
    desc: 'Full platform governance, user management, and GitOps approval authority.',
    permissions: ['Control Plane Admin', 'User Management', 'GitOps Promotion', 'Execute & Approve'],
    color: 'from-purple-500/20 to-purple-600/5 border-purple-500/30 hover:border-purple-500/60',
    badgeBg: 'bg-purple-500/10 text-purple-400 border-purple-500/20',
  },
  {
    role: 'write',
    username: 'writer',
    password: 'write123',
    label: 'Spec Author / Writer',
    roleBadge: 'Engineering',
    desc: 'Author agent specs, configure MCP tools, and stage Git branch commits.',
    permissions: ['Agent Spec Authoring', 'MCP Configuration', 'Python Worker Tools', 'Step Diffing'],
    color: 'from-blue-500/20 to-blue-600/5 border-blue-500/30 hover:border-blue-500/60',
    badgeBg: 'bg-blue-500/10 text-blue-400 border-blue-500/20',
  },
  {
    role: 'execute',
    username: 'executor',
    password: 'exec123',
    label: 'Workflow Operator',
    roleBadge: 'Operations',
    desc: 'Execute agent workflows, stream step telemetry, and resolve HITL approvals.',
    permissions: ['Run Execution', 'HITL Approvals', 'Step Replay & Rewind', 'Runtime Metrics'],
    color: 'from-emerald-500/20 to-emerald-600/5 border-emerald-500/30 hover:border-emerald-500/60',
    badgeBg: 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20',
  },
  {
    role: 'read',
    username: 'reader',
    password: 'read123',
    label: 'Platform Viewer',
    roleBadge: 'Viewer',
    desc: 'Read-only exploration of agent specifications, executions, and cluster topology.',
    permissions: ['View Agent Specs', 'Read Execution Logs', 'Cluster Status Inspection', 'Audit Trails'],
    color: 'from-zinc-800/40 to-zinc-900/20 border-zinc-700/50 hover:border-zinc-500/60',
    badgeBg: 'bg-zinc-800 text-zinc-300 border-zinc-700/50',
  },
];

export const LoginView: React.FC<LoginViewProps> = ({
  onLoginSuccess,
  tenantId = 'default-tenant',
}) => {
  const [activeTab, setActiveTab] = useState<'quick' | 'credentials' | 'google' | 'oidc' | 'manual'>('quick');
  const [providers, setProviders] = useState<AuthProviderInfo[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadingRole, setLoadingRole] = useState<string | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Custom credentials form state
  const [username, setUsername] = useState('admin');
  const [password, setPassword] = useState('admin123');

  // Manual token input state
  const [manualToken, setManualToken] = useState('');

  // Discover configured providers on mount
  useEffect(() => {
    const loadProviders = async () => {
      try {
        const list = await ApiClient.getAuthProviders();
        setProviders(list);
      } catch (err: any) {
        console.debug('Failed to load auth providers:', err);
      }
    };
    loadProviders();
  }, []);

  const handlePerformLogin = async (providerId: string, credential: string, roleName?: string) => {
    setLoading(true);
    if (roleName) setLoadingRole(roleName);
    setErrorMessage(null);
    setSuccessMessage(null);

    try {
      const authRes = await ApiClient.exchangeToken(providerId, credential, window.location.origin, tenantId);
      const user = authRes.user;
      setSuccessMessage(`Welcome back, ${user.name}!`);

      setTimeout(() => {
        onLoginSuccess({
          userId: user.userId,
          name: user.name,
          email: user.email,
          groups: user.groups,
          isSystemAdmin: user.isSystemAdmin,
          avatarUrl: user.avatarUrl,
          provider: user.provider,
          status: user.status,
          tenantId: user.tenantId,
        });
      }, 400);
    } catch (err: any) {
      setErrorMessage(err?.message || 'Authentication failed. Please verify credentials.');
    } finally {
      setLoading(false);
      setLoadingRole(null);
    }
  };

  const handleGoogleRedirect = async () => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const urlInfo = await ApiClient.getAuthorizationUrl('google', window.location.origin);
      if (urlInfo.authorizationUrl) {
        window.location.href = urlInfo.authorizationUrl;
      } else {
        throw new Error('Google OAuth endpoint URL is not configured on control plane.');
      }
    } catch (err: any) {
      setErrorMessage(err?.message || 'Google OAuth is not configured on this cluster. Use Static Role login.');
      setLoading(false);
    }
  };

  const handleManualTokenSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!manualToken.trim()) {
      setErrorMessage('Please enter a valid JWT token');
      return;
    }
    setLoading(true);
    setErrorMessage(null);
    try {
      ApiClient.setAuthToken(manualToken.trim());
      const user = await ApiClient.getCurrentUser(tenantId);
      if (!user) {
        ApiClient.setAuthToken(null);
        throw new Error('Invalid or expired JWT token');
      }
      setSuccessMessage(`Authenticated as ${user.name}`);
      setTimeout(() => {
        onLoginSuccess({
          userId: user.userId,
          name: user.name,
          email: user.email,
          groups: user.groups,
          isSystemAdmin: user.isSystemAdmin,
          avatarUrl: user.avatarUrl,
          provider: user.provider,
          status: user.status,
          tenantId: user.tenantId,
        });
      }, 400);
    } catch (err: any) {
      setErrorMessage(err?.message || 'Failed to validate JWT token.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen bg-zinc-950 text-zinc-100 flex flex-col justify-center items-center px-4 py-12 relative overflow-hidden font-sans select-none">
      {/* Background radial gradient accent */}
      <div className="absolute top-1/4 left-1/2 -translate-x-1/2 -translate-y-1/2 w-[700px] h-[500px] bg-gradient-to-tr from-blue-600/10 via-purple-600/10 to-transparent blur-3xl pointer-events-none rounded-full" />
      <div className="absolute inset-0 bg-[radial-gradient(#27272a_1px,transparent_1px)] [background-size:24px_24px] opacity-25 pointer-events-none" />

      {/* Main Container */}
      <div className="w-full max-w-2xl relative z-10 flex flex-col items-center">
        {/* Brand Header */}
        <div className="flex flex-col items-center text-center mb-8">
          <div className="h-14 w-14 rounded-2xl bg-zinc-900 border border-zinc-800 flex items-center justify-center text-blue-400 shadow-xl shadow-blue-500/10 mb-4 ring-1 ring-zinc-700/50">
            <Shield className="w-7 h-7" />
          </div>
          <div className="flex items-center gap-2 mb-1.5">
            <h1 className="text-2xl font-bold tracking-tight text-white">Agent Platform</h1>
            <span className="text-[10px] font-mono uppercase px-2 py-0.5 rounded-full bg-blue-500/10 text-blue-400 border border-blue-500/20 font-semibold">
              v0.1.0
            </span>
          </div>
          <p className="text-sm text-zinc-400 max-w-md">
            Spec-Driven Enterprise AI Agent Mesh & Governance Control Plane
          </p>
          <div className="flex items-center gap-2 mt-3 text-xs text-zinc-500">
            <span className="flex h-2 w-2 relative">
              <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-emerald-400 opacity-75"></span>
              <span className="relative inline-flex rounded-full h-2 w-2 bg-emerald-500"></span>
            </span>
            <span>Local Cluster Active (Java 25 + Python 3.14)</span>
          </div>
        </div>

        {/* Auth Box */}
        <div className="w-full rounded-2xl bg-zinc-900/90 border border-zinc-800 shadow-2xl backdrop-blur-xl overflow-hidden p-6 sm:p-8">
          {/* Top Banner Tab Bar */}
          <div className="flex flex-wrap gap-1.5 p-1 bg-zinc-950/60 rounded-xl border border-zinc-800/80 mb-6 text-xs">
            <button
              onClick={() => {
                setActiveTab('quick');
                setErrorMessage(null);
              }}
              className={`flex-1 min-w-[120px] flex items-center justify-center gap-1.5 py-2 px-3 rounded-lg font-medium transition ${
                activeTab === 'quick'
                  ? 'bg-zinc-800 text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Sparkles className="w-3.5 h-3.5 text-purple-400" />
              <span>Quick Sign-In</span>
            </button>
            <button
              onClick={() => {
                setActiveTab('credentials');
                setErrorMessage(null);
              }}
              className={`flex-1 min-w-[120px] flex items-center justify-center gap-1.5 py-2 px-3 rounded-lg font-medium transition ${
                activeTab === 'credentials'
                  ? 'bg-zinc-800 text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <KeyRound className="w-3.5 h-3.5 text-amber-400" />
              <span>Credentials</span>
            </button>
            <button
              onClick={() => {
                setActiveTab('google');
                setErrorMessage(null);
              }}
              className={`flex-1 min-w-[100px] flex items-center justify-center gap-1.5 py-2 px-3 rounded-lg font-medium transition ${
                activeTab === 'google'
                  ? 'bg-zinc-800 text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <svg className="w-3.5 h-3.5" viewBox="0 0 24 24">
                <path
                  fill="#4285F4"
                  d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
                />
                <path
                  fill="#34A853"
                  d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
                />
                <path
                  fill="#FBBC05"
                  d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
                />
                <path
                  fill="#EA4335"
                  d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
                />
              </svg>
              <span>Google</span>
            </button>
            <button
              onClick={() => {
                setActiveTab('oidc');
                setErrorMessage(null);
              }}
              className={`flex-1 min-w-[100px] flex items-center justify-center gap-1.5 py-2 px-3 rounded-lg font-medium transition ${
                activeTab === 'oidc'
                  ? 'bg-zinc-800 text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Globe className="w-3.5 h-3.5 text-indigo-400" />
              <span>Enterprise IdP</span>
            </button>
            <button
              onClick={() => {
                setActiveTab('manual');
                setErrorMessage(null);
              }}
              className={`flex-1 min-w-[90px] flex items-center justify-center gap-1.5 py-2 px-3 rounded-lg font-medium transition ${
                activeTab === 'manual'
                  ? 'bg-zinc-800 text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Key className="w-3.5 h-3.5 text-zinc-400" />
              <span>Token</span>
            </button>
          </div>

          {/* Feedback Messages */}
          {errorMessage && (
            <div className="mb-5 flex items-start gap-2.5 p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-300 text-xs animate-shake">
              <AlertCircle className="w-4 h-4 shrink-0 mt-0.5 text-rose-400" />
              <div className="flex-1">{errorMessage}</div>
            </div>
          )}

          {successMessage && (
            <div className="mb-5 flex items-center gap-2.5 p-3 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-emerald-300 text-xs">
              <CheckCircle2 className="w-4 h-4 shrink-0 text-emerald-400" />
              <div className="flex-1 font-medium">{successMessage}</div>
            </div>
          )}

          {/* Tab 1: Quick Role Sign-In */}
          {activeTab === 'quick' && (
            <div className="space-y-3.5">
              <div className="text-xs text-zinc-400 mb-2">
                Select an enterprise persona to sign in with genuine role-scoped JWT credentials:
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                {PRESET_ROLES.map((preset) => {
                  const isRoleLoading = loadingRole === preset.role;
                  return (
                    <div
                      key={preset.role}
                      className={`group relative rounded-xl border p-4 bg-gradient-to-b ${preset.color} transition flex flex-col justify-between`}
                    >
                      <div>
                        <div className="flex items-center justify-between mb-1.5">
                          <span className={`text-[10px] font-mono uppercase px-2 py-0.5 rounded-md font-semibold border ${preset.badgeBg}`}>
                            {preset.roleBadge}
                          </span>
                          <span className="text-[11px] font-mono text-zinc-500">
                            {preset.username}
                          </span>
                        </div>
                        <h3 className="text-sm font-semibold text-white group-hover:text-blue-300 transition">
                          {preset.label}
                        </h3>
                        <p className="text-[11px] text-zinc-400 mt-1 line-clamp-2">
                          {preset.desc}
                        </p>

                        <div className="mt-3 flex flex-wrap gap-1">
                          {preset.permissions.slice(0, 2).map((perm) => (
                            <span key={perm} className="text-[9px] px-1.5 py-0.5 rounded bg-zinc-900/60 text-zinc-400 border border-zinc-800">
                              {perm}
                            </span>
                          ))}
                        </div>
                      </div>

                      <button
                        type="button"
                        disabled={loading}
                        onClick={() => handlePerformLogin('static', `${preset.username}:${preset.password}`, preset.role)}
                        className="mt-4 w-full flex items-center justify-center gap-2 py-2 px-3 rounded-lg bg-zinc-800 hover:bg-zinc-700 text-white text-xs font-medium border border-zinc-700/60 transition disabled:opacity-50"
                      >
                        {isRoleLoading ? (
                          <RefreshCw className="w-3.5 h-3.5 animate-spin text-blue-400" />
                        ) : (
                          <>
                            <span>Sign in as {preset.role}</span>
                            <ArrowRight className="w-3.5 h-3.5 text-zinc-400 group-hover:translate-x-0.5 transition" />
                          </>
                        )}
                      </button>
                    </div>
                  );
                })}
              </div>
            </div>
          )}

          {/* Tab 2: Custom Credentials Form */}
          {activeTab === 'credentials' && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                handlePerformLogin('static', `${username.trim()}:${password.trim()}`);
              }}
              className="space-y-4"
            >
              <div className="text-xs text-zinc-400 mb-2">
                Enter your platform username and password to authenticate via Static Identity Provider:
              </div>

              <div>
                <label className="block text-xs font-medium text-zinc-300 mb-1.5">
                  Username
                </label>
                <div className="relative">
                  <div className="absolute inset-y-0 left-0 pl-3 flex items-center pointer-events-none text-zinc-500">
                    <User className="w-4 h-4" />
                  </div>
                  <input
                    type="text"
                    required
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    placeholder="e.g. admin, writer, executor, reader"
                    className="w-full pl-9 pr-3 py-2 bg-zinc-950 border border-zinc-800 rounded-xl text-xs text-white placeholder-zinc-600 focus:outline-none focus:border-blue-500/60 focus:ring-1 focus:ring-blue-500/30 transition"
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-medium text-zinc-300 mb-1.5">
                  Password
                </label>
                <div className="relative">
                  <div className="absolute inset-y-0 left-0 pl-3 flex items-center pointer-events-none text-zinc-500">
                    <Lock className="w-4 h-4" />
                  </div>
                  <input
                    type="password"
                    required
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="Enter password"
                    className="w-full pl-9 pr-3 py-2 bg-zinc-950 border border-zinc-800 rounded-xl text-xs text-white placeholder-zinc-600 focus:outline-none focus:border-blue-500/60 focus:ring-1 focus:ring-blue-500/30 transition"
                  />
                </div>
                <p className="text-[11px] text-zinc-500 mt-1.5">
                  Defaults: <code className="text-zinc-400">admin / admin123</code>, <code className="text-zinc-400">writer / write123</code>, <code className="text-zinc-400">executor / exec123</code>
                </p>
              </div>

              <button
                type="submit"
                disabled={loading}
                className="w-full flex items-center justify-center gap-2 py-2.5 px-4 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold shadow-lg shadow-blue-500/20 transition disabled:opacity-50"
              >
                {loading ? (
                  <RefreshCw className="w-4 h-4 animate-spin text-white" />
                ) : (
                  <>
                    <LogIn className="w-4 h-4" />
                    <span>Sign In with Credentials</span>
                  </>
                )}
              </button>
            </form>
          )}

          {/* Tab 3: Google Workspace SSO */}
          {activeTab === 'google' && (
            <div className="space-y-4 py-2">
              <div className="text-center p-4 rounded-xl bg-zinc-950/50 border border-zinc-800/80">
                <div className="w-12 h-12 rounded-xl bg-white/5 border border-zinc-700/50 flex items-center justify-center mx-auto mb-3">
                  <svg className="w-6 h-6" viewBox="0 0 24 24">
                    <path
                      fill="#4285F4"
                      d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
                    />
                    <path
                      fill="#34A853"
                      d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
                    />
                    <path
                      fill="#FBBC05"
                      d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
                    />
                    <path
                      fill="#EA4335"
                      d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
                    />
                  </svg>
                </div>
                <h4 className="text-sm font-semibold text-white">Google Workspace SSO</h4>
                <p className="text-xs text-zinc-400 mt-1 max-w-sm mx-auto">
                  Single Sign-On with verified enterprise domain account and profile federation.
                </p>
              </div>

              <button
                type="button"
                disabled={loading}
                onClick={handleGoogleRedirect}
                className="w-full flex items-center justify-center gap-2.5 py-2.5 px-4 rounded-xl bg-white text-zinc-900 hover:bg-zinc-100 text-xs font-semibold shadow-md transition disabled:opacity-50"
              >
                {loading ? (
                  <RefreshCw className="w-4 h-4 animate-spin text-zinc-900" />
                ) : (
                  <>
                    <svg className="w-4 h-4" viewBox="0 0 24 24">
                      <path
                        fill="#4285F4"
                        d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
                      />
                      <path
                        fill="#34A853"
                        d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
                      />
                      <path
                        fill="#FBBC05"
                        d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
                      />
                      <path
                        fill="#EA4335"
                        d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
                      />
                    </svg>
                    <span>Sign in with Google</span>
                  </>
                )}
              </button>

              <div className="p-3 rounded-lg bg-zinc-950 border border-zinc-800 text-[11px] text-zinc-500">
                <span className="font-semibold text-zinc-400">Note:</span> Configure <code className="text-zinc-300">GOOGLE_CLIENT_ID</code> and <code className="text-zinc-300">GOOGLE_CLIENT_SECRET</code> in <code className="text-zinc-300">.env</code> to activate live Google OAuth redirect.
              </div>
            </div>
          )}

          {/* Tab 4: Enterprise IdP */}
          {activeTab === 'oidc' && (
            <div className="space-y-4 py-2">
              <div className="p-4 rounded-xl bg-zinc-950/50 border border-zinc-800 text-xs text-zinc-400 space-y-2">
                <div className="font-semibold text-zinc-200 flex items-center gap-2">
                  <Globe className="w-4 h-4 text-indigo-400" />
                  <span>Enterprise OpenID Connect / SAML 2.0</span>
                </div>
                <p className="text-[11px]">
                  Federate access using Okta, Microsoft Entra ID (Azure AD), or Keycloak. Configured via <code className="text-zinc-300">application.yml</code> under <code className="text-zinc-300">platform.security.auth.oidc</code>.
                </p>
              </div>

              <button
                type="button"
                disabled={loading}
                onClick={async () => {
                  try {
                    const info = await ApiClient.getAuthorizationUrl('oidc', window.location.origin);
                    if (info.authorizationUrl) {
                      window.location.href = info.authorizationUrl;
                    } else {
                      throw new Error('OIDC provider is not configured with an authorization URL.');
                    }
                  } catch (err: any) {
                    setErrorMessage(err?.message || 'OIDC Provider not configured. Use Static Roles.');
                  }
                }}
                className="w-full flex items-center justify-center gap-2 py-2.5 px-4 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold shadow-lg shadow-indigo-500/20 transition disabled:opacity-50"
              >
                <Globe className="w-4 h-4" />
                <span>Redirect to Corporate Identity Provider</span>
              </button>
            </div>
          )}

          {/* Tab 5: Direct Token */}
          {activeTab === 'manual' && (
            <form onSubmit={handleManualTokenSubmit} className="space-y-4">
              <div className="text-xs text-zinc-400 mb-2">
                Provide a signed Bearer JWT token directly for automation or service accounts:
              </div>

              <div>
                <label className="block text-xs font-medium text-zinc-300 mb-1.5">
                  Bearer Token
                </label>
                <textarea
                  rows={3}
                  required
                  value={manualToken}
                  onChange={(e) => setManualToken(e.target.value)}
                  placeholder="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9..."
                  className="w-full p-2.5 bg-zinc-950 border border-zinc-800 rounded-xl text-xs font-mono text-zinc-200 placeholder-zinc-600 focus:outline-none focus:border-blue-500/60 focus:ring-1 focus:ring-blue-500/30 transition resize-none"
                />
              </div>

              <button
                type="submit"
                disabled={loading}
                className="w-full flex items-center justify-center gap-2 py-2.5 px-4 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-white text-xs font-semibold border border-zinc-700/60 transition disabled:opacity-50"
              >
                {loading ? (
                  <RefreshCw className="w-4 h-4 animate-spin text-white" />
                ) : (
                  <>
                    <Key className="w-4 h-4 text-zinc-400" />
                    <span>Apply JWT Token</span>
                  </>
                )}
              </button>
            </form>
          )}

          {/* Footer tenant indicator */}
          <div className="mt-6 pt-4 border-t border-zinc-800/80 flex items-center justify-between text-[11px] text-zinc-500">
            <span>Tenant: <strong className="text-zinc-400 font-mono">{tenantId}</strong></span>
            <span>Auth Domain: <strong className="text-zinc-400 font-mono">auth.agentplatform.internal</strong></span>
          </div>
        </div>

        {/* Security Notice */}
        <p className="mt-6 text-center text-xs text-zinc-600">
          Protected by Enterprise Zero-Trust Access Control & HMAC-SHA256 Token Governance.
        </p>
      </div>
    </div>
  );
};
