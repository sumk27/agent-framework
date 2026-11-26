import React, { useState, useEffect, useCallback } from 'react';
import { Header, MainSection } from './components/Header';
import { AgentListView } from './views/AgentListView';
import { AgentWorkspaceView } from './views/AgentWorkspaceView';
import { RAGExplorerView } from './views/RAGExplorerView';
import { ClusterView } from './views/ClusterView';
import { SkillsCatalogView } from './views/SkillsCatalogView';
import { ModelsMcpsRegistryView } from './views/ModelsMcpsRegistryView';
import { UserManagementView } from './views/UserManagementView';
import { LoginView } from './views/LoginView';
import { LoginModal } from './components/LoginModal';
import { ToastProvider, useToast } from './components/Toast';
import { INITIAL_AGENTS, USER_PROFILES, AgentDefinition, UserProfile } from './api/agents';
import { ApiClient } from './api/client';

export const AppContent: React.FC = () => {
  const [currentSection, setCurrentSection] = useState<MainSection>('agents');
  const [agents, setAgents] = useState<AgentDefinition[]>(INITIAL_AGENTS);
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const [currentUser, setCurrentUser] = useState<UserProfile | null>(() => ApiClient.getCachedUser());
  const [authChecking, setAuthChecking] = useState<boolean>(true);
  const [isLoginModalOpen, setIsLoginModalOpen] = useState(false);
  const [gitInfo, setGitInfo] = useState<{ branch: string; environment: string; commitSha?: string }>({
    branch: 'main',
    environment: 'prod',
  });
  const { toast } = useToast();

  // Validate or restore authentication session (including OAuth URL redirect handling)
  useEffect(() => {
    const initAuth = async () => {
      // 1. Check for OAuth authorization code callback in URL query (?code=... & state=...)
      try {
        const urlParams = new URLSearchParams(window.location.search);
        const code = urlParams.get('code');
        const provider = urlParams.get('state') || 'google';

        if (code) {
          try {
            const authRes = await ApiClient.exchangeToken(provider, code, window.location.origin);
            if (authRes?.user) {
              const user: UserProfile = {
                userId: authRes.user.userId,
                name: authRes.user.name,
                email: authRes.user.email,
                groups: authRes.user.groups,
                isSystemAdmin: authRes.user.isSystemAdmin,
                avatarUrl: authRes.user.avatarUrl,
                provider: authRes.user.provider,
                status: authRes.user.status,
                tenantId: authRes.user.tenantId,
              };
              ApiClient.setCachedUser(user);
              setCurrentUser(user);
              window.history.replaceState({}, document.title, window.location.pathname);
              setAuthChecking(false);
              toast({
                type: 'success',
                title: 'Signed In via SSO',
                description: `Welcome back, ${user.name}!`,
              });
              return;
            }
          } catch (err: any) {
            console.error('OAuth code exchange error:', err);
            toast({
              type: 'error',
              title: 'SSO Authentication Failed',
              description: err.message || 'Failed to exchange authorization code',
            });
          }
        }
      } catch (err) {
        console.debug('Error parsing URL params:', err);
      }

      // 2. Validate existing token with /v1/auth/me
      const token = ApiClient.getAuthToken();
      if (token) {
        try {
          const userAcc = await ApiClient.getCurrentUser();
          if (userAcc) {
            const user: UserProfile = {
              userId: userAcc.userId,
              name: userAcc.name,
              email: userAcc.email,
              groups: userAcc.groups,
              isSystemAdmin: userAcc.isSystemAdmin,
              avatarUrl: userAcc.avatarUrl,
              provider: userAcc.provider,
              status: userAcc.status,
              tenantId: userAcc.tenantId,
            };
            ApiClient.setCachedUser(user);
            setCurrentUser(user);
          } else {
            ApiClient.logout();
            setCurrentUser(null);
          }
        } catch {
          ApiClient.logout();
          setCurrentUser(null);
        }
      } else {
        ApiClient.logout();
        setCurrentUser(null);
      }

      setAuthChecking(false);
    };

    initAuth();
  }, [toast]);

  const loadAgentsFromBackend = useCallback(async () => {
    try {
      const backendAgents = await ApiClient.getAgents();
      if (backendAgents && backendAgents.length > 0) {
        setAgents(backendAgents);
        const first = backendAgents[0];
        if (first.gitBranch) {
          setGitInfo({
            branch: first.gitBranch,
            environment: first.environment || 'prod',
            commitSha: first.gitCommitSha,
          });
        }
      }
    } catch (err) {
      console.warn('Backend in-memory/Redis agents fetch error, falling back to bundled specs:', err);
    }
  }, []);

  useEffect(() => {
    if (currentUser) {
      loadAgentsFromBackend();
    }
  }, [currentUser, loadAgentsFromBackend]);

  const handleSyncGit = async () => {
    try {
      const report = await ApiClient.syncFromGit();
      setGitInfo({
        branch: report.branch,
        environment: report.environment || 'prod',
        commitSha: report.commitSha,
      });
      await loadAgentsFromBackend();
      toast({
        type: 'success',
        title: 'Git Synced to Memory/Redis',
        description: `Ingested ${report.agentsLoaded} declarative agents from branch '${report.branch}' [${report.environment || 'prod'}] (commit: ${report.commitSha.substring(0, 7)})`,
      });
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Git Sync Failed',
        description: err?.message || 'Failed to sync agents from Git repository',
      });
    }
  };

  const handleUpdateAgent = (updated: AgentDefinition) => {
    setAgents((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
  };

  const handleLogout = () => {
    ApiClient.logout();
    setCurrentUser(null);
    setSelectedAgentId(null);
    setCurrentSection('agents');
    toast({
      type: 'info',
      title: 'Signed Out',
      description: 'Enterprise session terminated. Returned to login screen.',
    });
  };

  const handleSwitchRole = async (targetUser: UserProfile) => {
    try {
      const credentialMap: Record<string, string> = {
        'admin@company.com': 'admin:admin123',
        'admin': 'admin:admin123',
        'writer@company.com': 'writer:write123',
        'writer': 'writer:write123',
        'executor@company.com': 'executor:exec123',
        'executor': 'executor:exec123',
        'reader@company.com': 'reader:read123',
        'reader': 'reader:read123',
      };
      const cred = credentialMap[targetUser.userId] || credentialMap[targetUser.email] || `${targetUser.userId}:admin123`;
      const authRes = await ApiClient.exchangeToken('static', cred);
      const u = authRes.user;
      const newUser: UserProfile = {
        userId: u.userId,
        name: u.name,
        email: u.email,
        groups: u.groups,
        isSystemAdmin: u.isSystemAdmin,
        avatarUrl: u.avatarUrl,
        provider: u.provider,
        status: u.status,
        tenantId: u.tenantId,
      };
      ApiClient.setCachedUser(newUser);
      setCurrentUser(newUser);
      toast({
        type: 'success',
        title: 'Switched Identity',
        description: `Now active as ${newUser.name} (${newUser.isSystemAdmin ? 'System Admin' : newUser.groups.join(', ') || 'Viewer'})`,
      });
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Role Switch Failed',
        description: err.message || 'Failed to authenticate role switch',
      });
    }
  };

  // 1. Initial authentication check spinner
  if (authChecking) {
    return (
      <div className="min-h-screen bg-zinc-950 flex flex-col items-center justify-center text-zinc-400 gap-3 select-none">
        <div className="w-8 h-8 rounded-full border-2 border-blue-500 border-t-transparent animate-spin" />
        <span className="text-xs font-mono uppercase tracking-widest text-zinc-500">
          Verifying Session...
        </span>
      </div>
    );
  }

  // 2. Unauthenticated Gate: Show dedicated Login Screen
  if (!currentUser) {
    return (
      <LoginView
        onLoginSuccess={(authedUser) => {
          ApiClient.setCachedUser(authedUser);
          setCurrentUser(authedUser);
          toast({
            type: 'success',
            title: 'Welcome Back',
            description: `Signed in as ${authedUser.name} (${authedUser.email})`,
          });
        }}
      />
    );
  }

  const selectedAgent = agents.find((a) => a.id === selectedAgentId) || null;

  // 3. Authenticated Workspace Layout
  return (
    <div className="min-h-screen bg-zinc-950 text-zinc-100 flex flex-col font-sans">
      <Header
        currentSection={currentSection}
        onSelectSection={(sec) => {
          setCurrentSection(sec);
          if (sec !== 'agents') setSelectedAgentId(null);
        }}
        selectedAgent={selectedAgent}
        onClearSelectedAgent={() => setSelectedAgentId(null)}
        currentUser={currentUser}
        onChangeUser={handleSwitchRole}
        userProfiles={USER_PROFILES}
        gitBranch={gitInfo.branch}
        gitEnvironment={gitInfo.environment}
        gitCommitSha={gitInfo.commitSha}
        onSyncGit={handleSyncGit}
        onOpenLoginModal={() => setIsLoginModalOpen(true)}
        onLogout={handleLogout}
      />

      <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 lg:px-8 py-6">
        {currentSection === 'agents' && (
          selectedAgent ? (
            <AgentWorkspaceView
              agent={selectedAgent}
              currentUser={currentUser}
              onBack={() => setSelectedAgentId(null)}
              onUpdateAgent={handleUpdateAgent}
            />
          ) : (
            <AgentListView
              agents={agents}
              onSelectAgent={(id) => setSelectedAgentId(id)}
              currentUser={currentUser}
            />
          )
        )}

        {currentSection === 'skills' && (
          <SkillsCatalogView
            currentUser={currentUser}
            onPromoteSuccess={(newAgent) => {
              loadAgentsFromBackend();
              if (newAgent?.metadata?.name) {
                setSelectedAgentId(newAgent.metadata.name);
                setCurrentSection('agents');
              }
            }}
          />
        )}

        {currentSection === 'models-mcps' && (
          <ModelsMcpsRegistryView currentUser={currentUser} />
        )}

        {currentSection === 'rag' && <RAGExplorerView />}
        {currentSection === 'cluster' && <ClusterView />}

        {currentSection === 'users' && (
          <UserManagementView
            currentUser={currentUser}
            onOpenLoginModal={() => setIsLoginModalOpen(true)}
          />
        )}
      </main>

      <LoginModal
        isOpen={isLoginModalOpen}
        onClose={() => setIsLoginModalOpen(false)}
        onLoginSuccess={(authedUser) => {
          ApiClient.setCachedUser(authedUser);
          setCurrentUser(authedUser);
          toast({
            type: 'success',
            title: 'Welcome Back',
            description: `Signed in as ${authedUser.name} (${authedUser.email})`,
          });
        }}
      />

      <footer className="border-t border-slate-900 bg-slate-950 py-4 text-center text-xs text-slate-500 font-mono">
        Enterprise Spec-Driven AI Agent Platform &middot; Option A Hybrid Architecture (Java 25 + Python 3.14)
      </footer>
    </div>
  );
};

export const App: React.FC = () => {
  return (
    <ToastProvider>
      <AppContent />
    </ToastProvider>
  );
};

export default App;
