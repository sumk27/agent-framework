import React, { useState } from 'react';
import { Header, MainSection } from './components/Header';
import { AgentListView } from './views/AgentListView';
import { AgentWorkspaceView } from './views/AgentWorkspaceView';
import { RAGExplorerView } from './views/RAGExplorerView';
import { ClusterView } from './views/ClusterView';
import { ToastProvider } from './components/Toast';
import { INITIAL_AGENTS, USER_PROFILES, AgentDefinition, UserProfile } from './api/agents';

export const App: React.FC = () => {
  const [currentSection, setCurrentSection] = useState<MainSection>('agents');
  const [agents] = useState<AgentDefinition[]>(INITIAL_AGENTS);
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const [currentUser, setCurrentUser] = useState<UserProfile>(USER_PROFILES[0]);

  const selectedAgent = agents.find((a) => a.id === selectedAgentId) || null;

  return (
    <ToastProvider>
      <div className="min-h-screen bg-slate-950 text-slate-100 flex flex-col font-sans">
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
        />

        <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 lg:px-8 py-6">
          {currentSection === 'agents' && (
            selectedAgent ? (
              <AgentWorkspaceView
                agent={selectedAgent}
                currentUser={currentUser}
                onBack={() => setSelectedAgentId(null)}
              />
            ) : (
              <AgentListView
                agents={agents}
                onSelectAgent={(id) => setSelectedAgentId(id)}
                currentUser={currentUser}
              />
            )
          )}

          {currentSection === 'rag' && <RAGExplorerView />}
          {currentSection === 'cluster' && <ClusterView />}
        </main>

        <footer className="border-t border-slate-900 bg-slate-950 py-4 text-center text-xs text-slate-500 font-mono">
          Enterprise Spec-Driven AI Agent Platform &middot; Option A Hybrid Architecture (Java 25 + Python 3.14)
        </footer>
      </div>
    </ToastProvider>
  );
};

export default App;
