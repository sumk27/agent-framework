import React, { useState, useEffect, useCallback } from 'react';
import {
  Users,
  Shield,
  Search,
  Filter,
  RefreshCw,
  UserCheck,
  UserX,
  Edit2,
  Lock,
  Globe,
  Plus,
  CheckCircle2,
  AlertCircle,
  Clock,
  Sparkles,
  ExternalLink,
  ShieldAlert,
  KeyRound,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { UserAccount, AuthProviderInfo } from '../api/types';
import { UserProfile } from '../api/agents';
import { useToast } from '../components/Toast';

interface UserManagementViewProps {
  currentUser: UserProfile;
  tenantId?: string;
  onOpenLoginModal?: () => void;
}

const AVAILABLE_PLATFORM_GROUPS = [
  { id: 'platform-admin', label: 'Platform Admin', desc: 'Full administrative access across all services and agents' },
  { id: 'admins', label: 'Admins', desc: 'System administrator role' },
  { id: 'engineering', label: 'Engineering', desc: 'Access to agent spec studio, step testbench, and promotions' },
  { id: 'operator', label: 'Operator', desc: 'Permission to execute agents and interact with runs' },
  { id: 'customer-support', label: 'Customer Support', desc: 'Access to customer support workflows and knowledge' },
  { id: 'finance', label: 'Finance', desc: 'Financial calculations and billing tool access' },
  { id: 'security-compliance', label: 'Security & Compliance', desc: 'Auditing, ACL rules, and security controls' },
];

export const UserManagementView: React.FC<UserManagementViewProps> = ({
  currentUser,
  tenantId = 'default-tenant',
  onOpenLoginModal,
}) => {
  const [users, setUsers] = useState<UserAccount[]>([]);
  const [providers, setProviders] = useState<AuthProviderInfo[]>([]);
  const [loading, setLoading] = useState(true);
  const [searchQuery, setSearchQuery] = useState('');
  const [groupFilter, setGroupFilter] = useState('ALL');
  const [statusFilter, setStatusFilter] = useState('ALL');

  // Group editing state
  const [editingUser, setEditingUser] = useState<UserAccount | null>(null);
  const [selectedGroups, setSelectedGroups] = useState<string[]>([]);
  const [customGroupInput, setCustomGroupInput] = useState('');
  const [savingGroups, setSavingGroups] = useState(false);

  const { toast } = useToast();

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [userList, providerList] = await Promise.all([
        ApiClient.listUsers(tenantId),
        ApiClient.getAuthProviders(),
      ]);
      setUsers(userList);
      setProviders(providerList);
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Failed to load users',
        description: err?.message || 'Unable to retrieve user directory from control plane.',
      });
    } finally {
      setLoading(false);
    }
  }, [tenantId, toast]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const handleToggleStatus = async (user: UserAccount) => {
    const newStatus = user.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE';
    try {
      await ApiClient.updateUserStatus(user.userId, newStatus, tenantId);
      toast({
        type: 'success',
        title: `User ${newStatus === 'ACTIVE' ? 'Activated' : 'Suspended'}`,
        description: `${user.name} (${user.email}) status updated to ${newStatus}.`,
      });
      loadData();
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Status update failed',
        description: err?.message || 'Failed to update user account status.',
      });
    }
  };

  const handleOpenEditGroups = (user: UserAccount) => {
    setEditingUser(user);
    setSelectedGroups([...user.groups]);
    setCustomGroupInput('');
  };

  const handleToggleGroup = (group: string) => {
    setSelectedGroups((prev) =>
      prev.includes(group) ? prev.filter((g) => g !== group) : [...prev, group]
    );
  };

  const handleAddCustomGroup = () => {
    const trimmed = customGroupInput.trim().toLowerCase();
    if (trimmed && !selectedGroups.includes(trimmed)) {
      setSelectedGroups((prev) => [...prev, trimmed]);
      setCustomGroupInput('');
    }
  };

  const handleSaveGroups = async () => {
    if (!editingUser) return;
    setSavingGroups(true);
    try {
      await ApiClient.updateUserGroups(editingUser.userId, selectedGroups, tenantId);
      toast({
        type: 'success',
        title: 'RBAC Groups Updated',
        description: `Successfully updated roles for ${editingUser.name}.`,
      });
      setEditingUser(null);
      loadData();
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Failed to update groups',
        description: err?.message || 'Server rejected the role update.',
      });
    } finally {
      setSavingGroups(false);
    }
  };

  // Filter users
  const filteredUsers = users.filter((u) => {
    const matchesSearch =
      u.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
      u.email.toLowerCase().includes(searchQuery.toLowerCase()) ||
      u.userId.toLowerCase().includes(searchQuery.toLowerCase());

    const matchesGroup =
      groupFilter === 'ALL' || u.groups.includes(groupFilter);

    const matchesStatus =
      statusFilter === 'ALL' || u.status === statusFilter;

    return matchesSearch && matchesGroup && matchesStatus;
  });

  const totalUsers = users.length;
  const activeUsers = users.filter((u) => u.status === 'ACTIVE').length;
  const adminUsers = users.filter((u) => u.isSystemAdmin || u.groups.includes('platform-admin')).length;
  const googleConfigured = providers.some((p) => p.providerId === 'google');
  const staticConfigured = providers.some((p) => p.providerId === 'static' && p.configured);

  return (
    <div className="space-y-6">
      {/* View Header */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-zinc-800">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-xl font-bold tracking-tight text-zinc-100">User Management & Directory</h1>
            <span className="px-2 py-0.5 text-[10px] font-mono uppercase bg-blue-500/10 text-blue-400 border border-blue-500/20 rounded-md">
              Tenant: {tenantId}
            </span>
          </div>
          <p className="text-xs text-zinc-400 mt-1">
            Enterprise RBAC administration, Google Workspace SSO integration, and Just-In-Time user provisioning.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <button
            onClick={() => loadData()}
            disabled={loading}
            className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-lg bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white hover:bg-zinc-800 transition"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span>Reload</span>
          </button>
          {onOpenLoginModal && (
            <button
              onClick={onOpenLoginModal}
              className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-lg bg-blue-600 hover:bg-blue-500 text-white transition shadow-sm"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>Simulate / Authenticate User</span>
            </button>
          )}
        </div>
      </div>

      {/* KPI & SSO Status Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        {/* Card 1: Total Directory Users */}
        <div className="p-4 rounded-xl bg-zinc-900/60 border border-zinc-800">
          <div className="flex items-center justify-between text-zinc-400 mb-2">
            <span className="text-xs font-medium">Provisioned Users</span>
            <Users className="w-4 h-4 text-blue-400" />
          </div>
          <div className="text-2xl font-bold font-mono text-zinc-100">{totalUsers}</div>
          <p className="text-[11px] text-zinc-500 mt-1">Stored in tenant user store</p>
        </div>

        {/* Card 2: Active Accounts */}
        <div className="p-4 rounded-xl bg-zinc-900/60 border border-zinc-800">
          <div className="flex items-center justify-between text-zinc-400 mb-2">
            <span className="text-xs font-medium">Active Accounts</span>
            <UserCheck className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="text-2xl font-bold font-mono text-emerald-400">{activeUsers}</div>
          <p className="text-[11px] text-zinc-500 mt-1">Authorized for run execution</p>
        </div>

        {/* Card 3: Platform Admins */}
        <div className="p-4 rounded-xl bg-zinc-900/60 border border-zinc-800">
          <div className="flex items-center justify-between text-zinc-400 mb-2">
            <span className="text-xs font-medium">Administrators</span>
            <Shield className="w-4 h-4 text-purple-400" />
          </div>
          <div className="text-2xl font-bold font-mono text-purple-400">{adminUsers}</div>
          <p className="text-[11px] text-zinc-500 mt-1">System & security admins</p>
        </div>

        {/* Card 4: SSO Identity Provider */}
        <div className="p-4 rounded-xl bg-zinc-900/60 border border-zinc-800">
          <div className="flex items-center justify-between text-zinc-400 mb-2">
            <span className="text-xs font-medium">Authentication Modes</span>
            <Globe className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="flex items-center gap-2">
            <span className="w-2 h-2 rounded-full bg-emerald-400 shadow-[0_0_6px_rgba(52,211,153,0.5)]" />
            <span className="text-xs font-semibold text-zinc-200">
              Google SSO {staticConfigured ? '& Static Roles' : ''}
            </span>
          </div>
          <p className="text-[11px] text-zinc-500 mt-1">Configurable multi-provider auth</p>
        </div>
      </div>

      {/* Filter & Search Toolbar */}
      <div className="flex flex-col sm:flex-row items-center gap-3 p-3 bg-zinc-900/40 rounded-xl border border-zinc-800">
        <div className="relative flex-1 w-full">
          <Search className="w-3.5 h-3.5 text-zinc-500 absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search by name, email, or user identifier..."
            className="w-full bg-zinc-900/90 border border-zinc-800 rounded-lg pl-9 pr-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus:outline-none focus:border-blue-500"
          />
        </div>

        <div className="flex items-center gap-2 w-full sm:w-auto">
          <select
            value={groupFilter}
            onChange={(e) => setGroupFilter(e.target.value)}
            className="bg-zinc-900 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-xs text-zinc-300 focus:outline-none focus:border-blue-500"
          >
            <option value="ALL">All Groups</option>
            <option value="platform-admin">Platform Admin</option>
            <option value="admins">Admins</option>
            <option value="engineering">Engineering</option>
            <option value="operator">Operator</option>
            <option value="customer-support">Customer Support</option>
            <option value="finance">Finance</option>
            <option value="security-compliance">Security & Compliance</option>
          </select>

          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            className="bg-zinc-900 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-xs text-zinc-300 focus:outline-none focus:border-blue-500"
          >
            <option value="ALL">All Status</option>
            <option value="ACTIVE">Active</option>
            <option value="SUSPENDED">Suspended</option>
          </select>
        </div>
      </div>

      {/* User Table */}
      <div className="rounded-xl border border-zinc-800 bg-zinc-950 overflow-hidden shadow-xs">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="bg-zinc-900/70 border-b border-zinc-800 text-zinc-400 font-mono text-[11px] uppercase tracking-wider">
              <tr>
                <th className="py-3 px-4">User</th>
                <th className="py-3 px-4">Identity Provider</th>
                <th className="py-3 px-4">RBAC Groups</th>
                <th className="py-3 px-4">Status</th>
                <th className="py-3 px-4">Last Login</th>
                <th className="py-3 px-4 text-right">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-800/60">
              {filteredUsers.length === 0 ? (
                <tr>
                  <td colSpan={6} className="py-8 text-center text-zinc-500 text-xs">
                    {loading ? 'Loading user directory...' : 'No users match the search filters.'}
                  </td>
                </tr>
              ) : (
                filteredUsers.map((user) => {
                  const isCurrent = user.userId === currentUser.userId;
                  return (
                    <tr
                      key={user.userId}
                      className="hover:bg-zinc-900/30 transition group"
                    >
                      {/* Column 1: User */}
                      <td className="py-3.5 px-4">
                        <div className="flex items-center gap-3">
                          {user.avatarUrl ? (
                            <img
                              src={user.avatarUrl}
                              alt={user.name}
                              className="w-8 h-8 rounded-full border border-zinc-700 object-cover"
                            />
                          ) : (
                            <div className="w-8 h-8 rounded-full bg-zinc-800 border border-zinc-700 flex items-center justify-center font-bold text-xs text-zinc-300">
                              {user.name.charAt(0).toUpperCase()}
                            </div>
                          )}
                          <div>
                            <div className="flex items-center gap-2">
                              <span className="font-semibold text-zinc-200">{user.name}</span>
                              {user.isSystemAdmin && (
                                <span className="px-1.5 py-0.2 rounded text-[10px] font-mono bg-purple-500/20 text-purple-300 border border-purple-500/30">
                                  System Admin
                                </span>
                              )}
                              {isCurrent && (
                                <span className="px-1.5 py-0.2 rounded text-[10px] font-mono bg-blue-500/20 text-blue-300 border border-blue-500/30">
                                  You
                                </span>
                              )}
                            </div>
                            <span className="text-[11px] text-zinc-500 font-mono">{user.email}</span>
                          </div>
                        </div>
                      </td>

                      {/* Column 2: Provider */}
                      <td className="py-3.5 px-4">
                        <div className="flex items-center gap-1.5">
                          {user.provider.toLowerCase().includes('google') ? (
                            <div className="flex items-center gap-1.5 px-2 py-0.5 rounded-md bg-zinc-900 border border-zinc-800 text-[11px]">
                              <svg className="w-3 h-3" viewBox="0 0 24 24">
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
                              <span className="text-zinc-300 font-medium">Google SSO</span>
                            </div>
                          ) : user.provider.toLowerCase().includes('static') ? (
                            <div className="flex items-center gap-1.5 px-2 py-0.5 rounded-md bg-amber-500/10 border border-amber-500/20 text-[11px] text-amber-300">
                              <KeyRound className="w-3 h-3 text-amber-400" />
                              <span className="font-medium">Static Auth</span>
                            </div>
                          ) : (
                            <span className="px-2 py-0.5 rounded-md bg-zinc-900 border border-zinc-800 text-[11px] font-mono text-zinc-400 capitalize">
                              {user.provider}
                            </span>
                          )}
                        </div>
                      </td>

                      {/* Column 3: Groups */}
                      <td className="py-3.5 px-4">
                        <div className="flex flex-wrap gap-1 max-w-xs">
                          {user.groups.length === 0 ? (
                            <span className="text-zinc-600 italic text-[11px]">No groups assigned</span>
                          ) : (
                            user.groups.map((g) => (
                              <span
                                key={g}
                                className="px-2 py-0.5 rounded text-[10px] font-mono bg-zinc-900 border border-zinc-800 text-zinc-300"
                              >
                                {g}
                              </span>
                            ))
                          )}
                        </div>
                      </td>

                      {/* Column 4: Status */}
                      <td className="py-3.5 px-4">
                        <span
                          className={`inline-flex items-center gap-1.5 px-2 py-0.5 rounded-full text-[10px] font-medium ${
                            user.status === 'ACTIVE'
                              ? 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/20'
                              : 'bg-rose-500/10 text-rose-400 border border-rose-500/20'
                          }`}
                        >
                          <span
                            className={`w-1.5 h-1.5 rounded-full ${
                              user.status === 'ACTIVE' ? 'bg-emerald-400' : 'bg-rose-400'
                            }`}
                          />
                          {user.status}
                        </span>
                      </td>

                      {/* Column 5: Last Login */}
                      <td className="py-3.5 px-4 text-zinc-400 text-[11px] font-mono">
                        {user.lastLoginAt ? (
                          <div className="flex items-center gap-1">
                            <Clock className="w-3 h-3 text-zinc-500" />
                            <span>{new Date(user.lastLoginAt).toLocaleString()}</span>
                          </div>
                        ) : (
                          <span className="text-zinc-600">Never</span>
                        )}
                      </td>

                      {/* Column 6: Actions */}
                      <td className="py-3.5 px-4 text-right">
                        <div className="flex items-center justify-end gap-1.5">
                          <button
                            onClick={() => handleOpenEditGroups(user)}
                            title="Edit RBAC Groups"
                            className="p-1.5 rounded-lg text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800 transition"
                          >
                            <Edit2 className="w-3.5 h-3.5" />
                          </button>
                          <button
                            onClick={() => handleToggleStatus(user)}
                            title={user.status === 'ACTIVE' ? 'Suspend Account' : 'Activate Account'}
                            className={`p-1.5 rounded-lg transition ${
                              user.status === 'ACTIVE'
                                ? 'text-zinc-500 hover:text-rose-400 hover:bg-rose-500/10'
                                : 'text-zinc-500 hover:text-emerald-400 hover:bg-emerald-500/10'
                            }`}
                          >
                            {user.status === 'ACTIVE' ? (
                              <UserX className="w-3.5 h-3.5" />
                            ) : (
                              <UserCheck className="w-3.5 h-3.5" />
                            )}
                          </button>
                        </div>
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Edit Groups Modal */}
      {editingUser && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
          <div className="w-full max-w-md rounded-2xl bg-zinc-950 border border-zinc-800 shadow-2xl p-6 text-zinc-100">
            <div className="flex items-center justify-between pb-3 border-b border-zinc-800">
              <div>
                <h3 className="text-sm font-semibold text-zinc-100">Edit RBAC Roles & Groups</h3>
                <p className="text-xs text-zinc-500">{editingUser.name} ({editingUser.email})</p>
              </div>
              <button
                onClick={() => setEditingUser(null)}
                className="text-zinc-500 hover:text-zinc-300 text-sm"
              >
                ✕
              </button>
            </div>

            <div className="my-4 space-y-2">
              <p className="text-xs text-zinc-400 font-medium">Platform Groups</p>
              <div className="space-y-1.5 max-h-56 overflow-y-auto pr-1">
                {AVAILABLE_PLATFORM_GROUPS.map((g) => {
                  const isChecked = selectedGroups.includes(g.id);
                  return (
                    <label
                      key={g.id}
                      className={`flex items-start gap-2.5 p-2 rounded-xl border cursor-pointer transition ${
                        isChecked
                          ? 'bg-blue-500/10 border-blue-500/30 text-blue-200'
                          : 'bg-zinc-900/40 border-zinc-800/80 text-zinc-400 hover:bg-zinc-900'
                      }`}
                    >
                      <input
                        type="checkbox"
                        checked={isChecked}
                        onChange={() => handleToggleGroup(g.id)}
                        className="mt-0.5 rounded border-zinc-700 text-blue-600 focus:ring-0"
                      />
                      <div className="text-xs">
                        <div className="font-semibold text-zinc-200">{g.label}</div>
                        <div className="text-[11px] text-zinc-500">{g.desc}</div>
                      </div>
                    </label>
                  );
                })}
              </div>

              {/* Custom Group Input */}
              <div className="pt-2">
                <label className="block text-[11px] font-medium text-zinc-400 mb-1">
                  Add Custom Group
                </label>
                <div className="flex gap-2">
                  <input
                    type="text"
                    value={customGroupInput}
                    onChange={(e) => setCustomGroupInput(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') {
                        e.preventDefault();
                        handleAddCustomGroup();
                      }
                    }}
                    placeholder="e.g. data-scientists, beta-testers"
                    className="flex-1 bg-zinc-900 border border-zinc-800 rounded-lg px-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus:outline-none focus:border-blue-500"
                  />
                  <button
                    onClick={handleAddCustomGroup}
                    disabled={!customGroupInput.trim()}
                    className="px-3 py-1.5 bg-zinc-800 hover:bg-zinc-700 text-xs rounded-lg font-medium transition disabled:opacity-50"
                  >
                    Add
                  </button>
                </div>
              </div>
            </div>

            <div className="flex justify-end gap-2 pt-3 border-t border-zinc-800">
              <button
                onClick={() => setEditingUser(null)}
                className="px-3 py-1.5 text-xs text-zinc-400 hover:text-zinc-200 rounded-lg transition"
              >
                Cancel
              </button>
              <button
                onClick={handleSaveGroups}
                disabled={savingGroups}
                className="px-4 py-1.5 text-xs font-medium rounded-lg bg-blue-600 hover:bg-blue-500 text-white transition disabled:opacity-50"
              >
                {savingGroups ? 'Saving...' : 'Save Groups'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
