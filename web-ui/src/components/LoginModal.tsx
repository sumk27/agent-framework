import React, { useState, useEffect } from 'react';
import {
  Shield,
  X,
  LogIn,
  CheckCircle2,
  AlertCircle,
  Key,
  Globe,
  Lock,
  Sparkles,
  ArrowRight,
  UserCheck,
  KeyRound,
  ShieldAlert,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { AuthProviderInfo } from '../api/types';
import { UserProfile } from '../api/agents';

interface LoginModalProps {
  isOpen: boolean;
  onClose: () => void;
  onLoginSuccess: (user: UserProfile) => void;
  tenantId?: string;
}

interface StaticRolePreset {
  role: 'admin' | 'write' | 'execute' | 'read';
  defaultUser: string;
  defaultPass: string;
  label: string;
  desc: string;
  groups: string[];
  badgeColor: string;
}

const STATIC_ROLES: StaticRolePreset[] = [
  {
    role: 'admin',
    defaultUser: 'admin',
    defaultPass: 'admin123',
    label: 'Admin',
    desc: 'System administrator & security authority',
    groups: ['platform-admin', 'admins'],
    badgeColor: 'border-purple-500/30 bg-purple-500/10 text-purple-300',
  },
  {
    role: 'write',
    defaultUser: 'writer',
    defaultPass: 'write123',
    label: 'Write / Spec Author',
    desc: 'Agent specs, tools catalog & git promotion',
    groups: ['engineering', 'spec-writer'],
    badgeColor: 'border-blue-500/30 bg-blue-500/10 text-blue-300',
  },
  {
    role: 'execute',
    defaultUser: 'executor',
    defaultPass: 'exec123',
    label: 'Execute / Operator',
    desc: 'Run executions, step streaming & approvals',
    groups: ['operator', 'executor'],
    badgeColor: 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300',
  },
  {
    role: 'read',
    defaultUser: 'reader',
    defaultPass: 'read123',
    label: 'Read / Viewer',
    desc: 'Read-only access to catalog & metrics',
    groups: ['viewer', 'reader'],
    badgeColor: 'border-zinc-700 bg-zinc-800 text-zinc-300',
  },
];

export const LoginModal: React.FC<LoginModalProps> = ({
  isOpen,
  onClose,
  onLoginSuccess,
  tenantId = 'default-tenant',
}) => {
  const [providers, setProviders] = useState<AuthProviderInfo[]>([]);
  const [selectedTab, setSelectedTab] = useState<'google' | 'static' | 'oidc' | 'manual'>('google');
  const [loading, setLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Static auth state
  const [selectedRole, setSelectedRole] = useState<'admin' | 'write' | 'execute' | 'read'>('admin');
  const [staticUsername, setStaticUsername] = useState('admin');
  const [staticPassword, setStaticPassword] = useState('admin123');

  // Manual token input state
  const [manualProvider, setManualProvider] = useState('google');
  const [manualCredential, setManualCredential] = useState('');

  useEffect(() => {
    if (!isOpen) {
      setErrorMessage(null);
      setSuccessMessage(null);
      return;
    }

    const loadProviders = async () => {
      try {
        const list = await ApiClient.getAuthProviders();
        setProviders(list);
      } catch (err: any) {
        console.warn('Failed to load auth providers:', err);
      }
    };
    loadProviders();
  }, [isOpen]);

  if (!isOpen) return null;

  const handlePerformLogin = async (providerId: string, credential: string) => {
    setLoading(true);
    setErrorMessage(null);
    setSuccessMessage(null);
    try {
      const authRes = await ApiClient.exchangeToken(providerId, credential, window.location.origin, tenantId);
      const user = authRes.user;
      setSuccessMessage(`Authenticated successfully as ${user.name}`);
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
        onClose();
      }, 600);
    } catch (err: any) {
      setErrorMessage(err?.message || 'Authentication failed. Please check credentials.');
    } finally {
      setLoading(false);
    }
  };

  const handleGoogleRedirect = async () => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const urlInfo = await ApiClient.getAuthorizationUrl('google', window.location.origin);
      if (urlInfo.authorizationUrl) {
        window.location.href = urlInfo.authorizationUrl;
      }
    } catch (err: any) {
      setErrorMessage(err?.message || 'Failed to initiate Google OAuth redirect.');
      setLoading(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
      <div className="relative w-full max-w-lg rounded-2xl bg-zinc-950 border border-zinc-800 shadow-2xl p-6 text-zinc-100 overflow-hidden">
        {/* Top Gradient Accent */}
        <div className="absolute top-0 left-0 right-0 h-1 bg-gradient-to-r from-blue-500 via-indigo-500 to-emerald-500" />

        {/* Header */}
        <div className="flex items-center justify-between pb-4 border-b border-zinc-800/80">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-zinc-900 border border-zinc-800 flex items-center justify-center text-blue-400">
              <Shield className="w-4 h-4" />
            </div>
            <div>
              <h2 className="text-base font-semibold text-zinc-100">Enterprise Authentication</h2>
              <p className="text-xs text-zinc-500">Sign in to access agents, tools, and execution runs</p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="p-1 rounded-lg text-zinc-400 hover:text-zinc-200 hover:bg-zinc-900 transition"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Tab Selection */}
        <div className="flex gap-1.5 p-1 bg-zinc-900/60 rounded-xl border border-zinc-800/80 my-4 text-xs">
          <button
            onClick={() => setSelectedTab('google')}
            className={`flex-1 flex items-center justify-center gap-1.5 py-2 rounded-lg font-medium transition ${
              selectedTab === 'google'
                ? 'bg-zinc-800 text-white shadow-xs'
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
            Google
          </button>
          <button
            onClick={() => setSelectedTab('static')}
            className={`flex-1 flex items-center justify-center gap-1.5 py-2 rounded-lg font-medium transition ${
              selectedTab === 'static'
                ? 'bg-zinc-800 text-white shadow-xs'
                : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <KeyRound className="w-3.5 h-3.5 text-amber-400" />
            Static Roles
          </button>
          <button
            onClick={() => setSelectedTab('oidc')}
            className={`flex-1 flex items-center justify-center gap-1.5 py-2 rounded-lg font-medium transition ${
              selectedTab === 'oidc'
                ? 'bg-zinc-800 text-white shadow-xs'
                : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <Globe className="w-3.5 h-3.5 text-indigo-400" />
            IdPs
          </button>
          <button
            onClick={() => setSelectedTab('manual')}
            className={`flex-1 flex items-center justify-center gap-1.5 py-2 rounded-lg font-medium transition ${
              selectedTab === 'manual'
                ? 'bg-zinc-800 text-white shadow-xs'
                : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <Key className="w-3.5 h-3.5 text-zinc-400" />
            Custom
          </button>
        </div>

        {/* Feedback Messages */}
        {errorMessage && (
          <div className="mb-4 flex items-start gap-2.5 p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-300 text-xs animate-shake">
            <AlertCircle className="w-4 h-4 shrink-0 text-rose-400 mt-0.5" />
            <span>{errorMessage}</span>
          </div>
        )}
        {successMessage && (
          <div className="mb-4 flex items-center gap-2.5 p-3 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-emerald-300 text-xs">
            <CheckCircle2 className="w-4 h-4 shrink-0 text-emerald-400" />
            <span>{successMessage}</span>
          </div>
        )}

        {/* TAB 1: Google Login */}
        {selectedTab === 'google' && (
          <div className="space-y-4">
            {/* Real Google Workspace Sign-In Button */}
            <div className="space-y-2">
              <button
                onClick={handleGoogleRedirect}
                disabled={loading}
                className="w-full flex items-center justify-center gap-3 py-3 px-4 rounded-xl bg-white text-zinc-900 font-medium text-sm hover:bg-zinc-100 transition shadow-lg disabled:opacity-50"
              >
                <svg className="w-5 h-5" viewBox="0 0 24 24">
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
                <span>Continue with Google Workspace</span>
              </button>
              <p className="text-center text-[11px] text-zinc-500">
                Automatic Just-In-Time (JIT) provisioning for corporate domains
              </p>
            </div>

            <div className="relative flex py-1 items-center">
              <div className="flex-grow border-t border-zinc-800" />
              <span className="flex-shrink mx-3 text-[10px] uppercase font-mono tracking-wider text-zinc-500">
                Or Quick Development Sign-In
              </span>
              <div className="flex-grow border-t border-zinc-800" />
            </div>

            {/* Quick Dev Personas */}
            <div className="space-y-2">
              <button
                onClick={() => handlePerformLogin('google', 'mock-google:admin@company.com')}
                disabled={loading}
                className="w-full flex items-center justify-between p-2.5 rounded-xl border border-zinc-800 bg-zinc-900/60 hover:bg-zinc-800/80 hover:border-zinc-700 transition text-left group"
              >
                <div className="flex items-center gap-2.5">
                  <div className="w-8 h-8 rounded-lg bg-blue-500/10 border border-blue-500/20 text-blue-400 flex items-center justify-center font-bold text-xs">
                    SA
                  </div>
                  <div>
                    <div className="flex items-center gap-1.5">
                      <span className="text-xs font-medium text-zinc-200">System Admin</span>
                      <span className="text-[10px] font-mono px-1 rounded bg-blue-500/20 text-blue-300">
                        admin@company.com
                      </span>
                    </div>
                    <span className="text-[11px] text-zinc-500">Full platform privileges & user management</span>
                  </div>
                </div>
                <ArrowRight className="w-4 h-4 text-zinc-600 group-hover:text-zinc-200 transition group-hover:translate-x-0.5" />
              </button>

              <button
                onClick={() => handlePerformLogin('google', 'mock-google:alice@company.com')}
                disabled={loading}
                className="w-full flex items-center justify-between p-2.5 rounded-xl border border-zinc-800 bg-zinc-900/60 hover:bg-zinc-800/80 hover:border-zinc-700 transition text-left group"
              >
                <div className="flex items-center gap-2.5">
                  <div className="w-8 h-8 rounded-lg bg-emerald-500/10 border border-emerald-500/20 text-emerald-400 flex items-center justify-center font-bold text-xs">
                    AC
                  </div>
                  <div>
                    <div className="flex items-center gap-1.5">
                      <span className="text-xs font-medium text-zinc-200">Alice Cooper</span>
                      <span className="text-[10px] font-mono px-1 rounded bg-zinc-800 text-zinc-400">
                        alice@company.com
                      </span>
                    </div>
                    <span className="text-[11px] text-zinc-500">Engineering & Finance groups</span>
                  </div>
                </div>
                <ArrowRight className="w-4 h-4 text-zinc-600 group-hover:text-zinc-200 transition group-hover:translate-x-0.5" />
              </button>

              <button
                onClick={() => handlePerformLogin('google', 'mock-google:bob@company.com')}
                disabled={loading}
                className="w-full flex items-center justify-between p-2.5 rounded-xl border border-zinc-800 bg-zinc-900/60 hover:bg-zinc-800/80 hover:border-zinc-700 transition text-left group"
              >
                <div className="flex items-center gap-2.5">
                  <div className="w-8 h-8 rounded-lg bg-purple-500/10 border border-purple-500/20 text-purple-400 flex items-center justify-center font-bold text-xs">
                    BM
                  </div>
                  <div>
                    <div className="flex items-center gap-1.5">
                      <span className="text-xs font-medium text-zinc-200">Bob Miller</span>
                      <span className="text-[10px] font-mono px-1 rounded bg-zinc-800 text-zinc-400">
                        bob@company.com
                      </span>
                    </div>
                    <span className="text-[11px] text-zinc-500">Customer Support operator</span>
                  </div>
                </div>
                <ArrowRight className="w-4 h-4 text-zinc-600 group-hover:text-zinc-200 transition group-hover:translate-x-0.5" />
              </button>
            </div>
          </div>
        )}

        {/* TAB 2: Configurable Static Role Authentication */}
        {selectedTab === 'static' && (
          <div className="space-y-4">
            <div className="flex items-center justify-between pb-1">
              <div>
                <span className="text-xs font-semibold text-zinc-200">Static Role Credentials</span>
                <p className="text-[11px] text-zinc-500">Log in with dedicated role accounts: admin, write, execute, or read</p>
              </div>
              <span
                className={`text-[9px] uppercase font-mono px-2 py-0.5 rounded-full ${
                  providers.some((p) => p.providerId === 'static' && p.configured)
                    ? 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/20'
                    : 'bg-zinc-800 text-zinc-400 border border-zinc-700/50'
                }`}
              >
                {providers.some((p) => p.providerId === 'static' && p.configured) ? 'Active' : 'Standby'}
              </span>
            </div>

            {/* 4 Role Selection Cards */}
            <div className="grid grid-cols-2 gap-2">
              {STATIC_ROLES.map((r) => {
                const isSelected = selectedRole === r.role;
                return (
                  <button
                    key={r.role}
                    type="button"
                    onClick={() => {
                      setSelectedRole(r.role);
                      setStaticUsername(r.defaultUser);
                      setStaticPassword(r.defaultPass);
                    }}
                    className={`p-2.5 rounded-xl border text-left transition ${
                      isSelected
                        ? 'bg-zinc-800/90 border-blue-500/50 shadow-xs ring-1 ring-blue-500/30'
                        : 'bg-zinc-900/60 border-zinc-800 hover:border-zinc-700 hover:bg-zinc-900'
                    }`}
                  >
                    <div className="flex items-center justify-between mb-1">
                      <span className="text-xs font-semibold text-zinc-200">{r.label}</span>
                      <span className={`text-[9px] font-mono px-1.5 py-0.2 rounded border ${r.badgeColor}`}>
                        {r.role}
                      </span>
                    </div>
                    <p className="text-[10px] text-zinc-400 line-clamp-1">{r.desc}</p>
                    <div className="mt-1.5 flex items-center gap-1 text-[10px] font-mono text-zinc-500">
                      <span>{r.defaultUser}</span>
                      <span>&bull;</span>
                      <span>{r.defaultPass}</span>
                    </div>
                  </button>
                );
              })}
            </div>

            {/* 1-Click Role Login Button */}
            <button
              onClick={() => handlePerformLogin('static', `${staticUsername}:${staticPassword}`)}
              disabled={loading}
              className="w-full flex items-center justify-center gap-2 py-2.5 rounded-xl bg-blue-600 hover:bg-blue-500 text-white font-medium text-xs transition shadow-md disabled:opacity-50"
            >
              <KeyRound className="w-3.5 h-3.5" />
              <span>One-Click Login as {STATIC_ROLES.find((r) => r.role === selectedRole)?.label}</span>
            </button>

            {/* Custom Static Credentials Form */}
            <div className="pt-2 border-t border-zinc-800/80 space-y-2.5">
              <span className="text-[10px] uppercase font-mono tracking-wider text-zinc-500">
                Or Custom Static Credentials
              </span>
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label className="block text-[10px] font-medium text-zinc-400 mb-1">
                    Username / Role Handle
                  </label>
                  <input
                    type="text"
                    value={staticUsername}
                    onChange={(e) => setStaticUsername(e.target.value)}
                    placeholder="admin, writer, reader..."
                    className="w-full bg-zinc-900 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 focus:outline-none focus:border-blue-500 font-mono"
                  />
                </div>
                <div>
                  <label className="block text-[10px] font-medium text-zinc-400 mb-1">
                    Password
                  </label>
                  <input
                    type="password"
                    value={staticPassword}
                    onChange={(e) => setStaticPassword(e.target.value)}
                    placeholder="Password"
                    className="w-full bg-zinc-900 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 focus:outline-none focus:border-blue-500 font-mono"
                  />
                </div>
              </div>
            </div>
          </div>
        )}

        {/* TAB 3: Configured Identity Providers (Extensible Framework) */}
        {selectedTab === 'oidc' && (
          <div className="space-y-3">
            <p className="text-xs text-zinc-400 mb-2">
              Registered identity providers discovered from the control plane registry:
            </p>

            {providers.length === 0 ? (
              <div className="p-4 rounded-xl bg-zinc-900/40 border border-zinc-800 text-center text-xs text-zinc-500">
                Loading providers from control plane...
              </div>
            ) : (
              providers.map((p) => (
                <div
                  key={p.providerId}
                  className="p-3 rounded-xl border border-zinc-800 bg-zinc-900/60 flex items-center justify-between"
                >
                  <div className="flex items-center gap-3">
                    <div className="w-7 h-7 rounded-lg bg-zinc-800 border border-zinc-700 flex items-center justify-center text-zinc-300 font-mono text-xs">
                      {p.providerId.substring(0, 2).toUpperCase()}
                    </div>
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="text-xs font-semibold text-zinc-200">{p.displayName}</span>
                        <span
                          className={`text-[9px] uppercase px-1.5 py-0.5 rounded font-mono ${
                            p.configured
                              ? 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/20'
                              : 'bg-zinc-800 text-zinc-500'
                          }`}
                        >
                          {p.configured ? 'Configured' : 'Offline / Standby'}
                        </span>
                      </div>
                      <span className="text-[11px] text-zinc-500 font-mono">ID: {p.providerId}</span>
                    </div>
                  </div>

                  <button
                    onClick={() => handlePerformLogin(p.providerId, `mock-${p.providerId}:user@company.com`)}
                    disabled={loading}
                    className="px-3 py-1.5 rounded-lg bg-zinc-800 hover:bg-zinc-700 text-xs font-medium text-zinc-200 transition"
                  >
                    Connect
                  </button>
                </div>
              ))
            )}

            <div className="mt-3 p-3 rounded-xl bg-blue-500/5 border border-blue-500/20 text-[11px] text-zinc-400 space-y-1">
              <div className="flex items-center gap-1.5 text-blue-400 font-medium">
                <Sparkles className="w-3.5 h-3.5" />
                <span>Extensible IdP Architecture</span>
              </div>
              <p>
                Add Okta, GitHub, Azure AD, or Keycloak via <code className="text-zinc-300">application.yml</code> or{' '}
                <code className="text-zinc-300">IdentityProviderRegistry</code> without redeploying frontend assets.
              </p>
            </div>
          </div>
        )}

        {/* TAB 3: Custom Token / Credential */}
        {selectedTab === 'manual' && (
          <div className="space-y-3">
            <div>
              <label className="block text-[11px] font-medium text-zinc-400 mb-1">
                Target Identity Provider
              </label>
              <select
                value={manualProvider}
                onChange={(e) => setManualProvider(e.target.value)}
                className="w-full bg-zinc-900 border border-zinc-800 rounded-xl px-3 py-2 text-xs text-zinc-200 focus:outline-none focus:border-blue-500"
              >
                <option value="google">Google OAuth 2.0 / OIDC (google)</option>
                <option value="okta">Okta Enterprise (okta)</option>
                <option value="generic">Universal OIDC (generic)</option>
              </select>
            </div>

            <div>
              <label className="block text-[11px] font-medium text-zinc-400 mb-1">
                Raw Token / Authorization Credential
              </label>
              <textarea
                value={manualCredential}
                onChange={(e) => setManualCredential(e.target.value)}
                placeholder="Paste Google ID Token (eyJ...), OAuth code, or mock-google:email@company.com"
                rows={3}
                className="w-full bg-zinc-900 border border-zinc-800 rounded-xl p-3 text-xs text-zinc-200 font-mono focus:outline-none focus:border-blue-500"
              />
            </div>

            <button
              onClick={() => handlePerformLogin(manualProvider, manualCredential)}
              disabled={loading || !manualCredential.trim()}
              className="w-full flex items-center justify-center gap-2 py-2.5 rounded-xl bg-blue-600 hover:bg-blue-500 text-white font-medium text-xs transition disabled:opacity-50"
            >
              <LogIn className="w-3.5 h-3.5" />
              <span>Validate & Issue Platform JWT</span>
            </button>
          </div>
        )}

        {/* Footer Security Badges */}
        <div className="mt-5 pt-3 border-t border-zinc-800/80 flex items-center justify-between text-[10px] text-zinc-500">
          <div className="flex items-center gap-1.5">
            <Lock className="w-3 h-3 text-zinc-400" />
            <span>Pure Java RFC 7519 HMAC-SHA256 JWT</span>
          </div>
          <div className="flex items-center gap-1.5">
            <UserCheck className="w-3 h-3 text-emerald-400" />
            <span>JIT Provisioning Enabled</span>
          </div>
        </div>
      </div>
    </div>
  );
};
