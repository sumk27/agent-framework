import React, { useState, useEffect, useCallback } from 'react';
import { Header, MainSection } from './components/Header';
import { AgentListView } from './views/AgentListView';
import { AgentWorkspaceView } from './views/AgentWorkspaceView';
import { RAGExplorerView } from './views/RAGExplorerView';
import { ClusterView } from './views/ClusterView';
import { ModelsMcpsRegistryView } from './views/ModelsMcpsRegistryView';
import { UserManagementView } from './views/UserManagementView';
import { LoginModal } from './components/LoginModal';
import { ToastProvider, useToast } from './components/Toast';
import { INITIAL_AGENTS, USER_PROFILES, AgentDefinition, UserProfile } from './api/agents';
import { ApiClient } from './api/client';

export const AppContent: React.FC = () => {
  const [currentSection, setCurrentSection] = useState<MainSection>('agents');
  const [agents, setAgents] = useState<AgentDefinition[]>(INITIAL_AGENTS);
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const [currentUser, setCurrentUser] = useState<UserProfile>(USER_PROFILES[0]);
  const [isLoginModalOpen, setIsLoginModalOpen] = useState(false);
  const [gitInfo, setGitInfo] = useState<{ branch: string; environment: string; commitSha?: string }>({
    branch: 'main',
    environment: 'prod',
  });
  const { toast } = useToast();

  // Try restoring authenticated user session from platform JWT
  useEffect(() => {
    const restoreSession = async () => {
      try {
        const user = await ApiClient.getCurrentUser();
        if (user) {
          setCurrentUser({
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
        }
      } catch (err) {
        console.debug('No active platform session restored:', err);
      }
    };
    restoreSession();
  }, []);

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
    loadAgentsFromBackend();
  }, [loadAgentsFromBackend]);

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

  const selectedAgent = agents.find((a) => a.id === selectedAgentId) || null;

  const handleUpdateAgent = (updated: AgentDefinition) => {
    setAgents((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
  };

  const handleLogout = () => {
    ApiClient.logout();
    setCurrentUser(USER_PROFILES[0]);
    toast({
      type: 'info',
      title: 'Signed Out',
      description: 'Enterprise session terminated. Reverted to default persona.',
    });
  };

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
        onChangeUser={setCurrentUser}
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
