import React, { useState, useRef, useEffect } from 'react';
import {
  Send,
  Zap,
  Radio,
  Clock,
  Coins,
  Bot,
  User,
  Copy,
  Check,
  Trash2,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { useToast } from '../components/Toast';
import { Button } from '../components/ui/Button';
import { cn } from '../lib/utils';

interface LiveChatViewProps {
  agentName: string;
}

interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  timestamp: string;
  tokens?: { prompt: number; completion: number; total: number };
  latencyMs?: number;
  streaming?: boolean;
}

export const LiveChatView: React.FC<LiveChatViewProps> = ({ agentName }) => {
  const { toast } = useToast();
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: 'init-1',
      role: 'assistant',
      content: `Hello! I am ${agentName}. How can I assist you with support inquiries, orders, or tax calculations today?`,
      timestamp: new Date().toLocaleTimeString(),
    },
  ]);
  const [inputPrompt, setInputPrompt] = useState('');
  const [streamingMode, setStreamingMode] = useState(true);
  const [isSending, setIsSending] = useState(false);
  const [sessionId, setSessionId] = useState(`sess-${Math.random().toString(36).substring(2, 9)}`);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const chatEndRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  const handleCopyMessage = (id: string, text: string) => {
    navigator.clipboard.writeText(text);
    setCopiedId(id);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Message content copied.' });
    setTimeout(() => setCopiedId(null), 2000);
  };

  const handleClearChat = () => {
    setMessages([
      {
        id: `init-${Date.now()}`,
        role: 'assistant',
        content: `Chat cleared. Ready for your next inquiry with ${agentName}.`,
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);
    toast({ type: 'info', title: 'Chat Reset', description: 'Conversation history cleared.' });
  };

  const handleNewSession = () => {
    const newId = `sess-${Math.random().toString(36).substring(2, 9)}`;
    setSessionId(newId);
    toast({ type: 'info', title: 'New Session Created', description: `Session ID updated: ${newId}` });
  };

  const handleSendMessage = async (customPrompt?: string) => {
    const textToSend = customPrompt || inputPrompt;
    if (!textToSend.trim() || isSending) return;

    const userMsg: ChatMessage = {
      id: `usr-${Date.now()}`,
      role: 'user',
      content: textToSend,
      timestamp: new Date().toLocaleTimeString(),
    };

    const newMessages = [...messages, userMsg];
    setMessages(newMessages);
    setInputPrompt('');
    setIsSending(true);

    const startTime = Date.now();

    if (streamingMode) {
      const assistantMsgId = `asst-${Date.now()}`;
      setMessages((prev) => [
        ...prev,
        {
          id: assistantMsgId,
          role: 'assistant',
          content: '',
          timestamp: new Date().toLocaleTimeString(),
          streaming: true,
        },
      ]);

      ApiClient.streamAgent(agentName, textToSend, sessionId, {
        onToken: (token: string) => {
          setMessages((prev) =>
            prev.map((m) => (m.id === assistantMsgId ? { ...m, content: m.content + token } : m))
          );
        },
        onError: (err: unknown) => {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId
                ? { ...m, content: m.content + `\n[Stream Error: ${err}]`, streaming: false }
                : m
            )
          );
          setIsSending(false);
        },
        onDone: () => {
          const elapsed = Date.now() - startTime;
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId ? { ...m, streaming: false, latencyMs: elapsed } : m
            )
          );
          setIsSending(false);
        },
      });
    } else {
      try {
        const res = await ApiClient.createChatCompletion(
          {
            model: agentName,
            messages: newMessages.map((m) => ({ role: m.role, content: m.content })),
          },
          sessionId
        );
        const elapsed = Date.now() - startTime;
        const answer = res.choices[0]?.message.content || 'No response';

        setMessages((prev) => [
          ...prev,
          {
            id: res.id,
            role: 'assistant',
            content: answer,
            timestamp: new Date().toLocaleTimeString(),
            tokens: res.usage
              ? {
                  prompt: res.usage.prompt_tokens,
                  completion: res.usage.completion_tokens,
                  total: res.usage.total_tokens,
                }
              : undefined,
            latencyMs: elapsed,
          },
        ]);
      } catch (err: unknown) {
        setMessages((prev) => [
          ...prev,
          {
            id: `err-${Date.now()}`,
            role: 'assistant',
            content: `Error invoking agent: ${err instanceof Error ? err.message : String(err)}`,
            timestamp: new Date().toLocaleTimeString(),
          },
        ]);
      } finally {
        setIsSending(false);
      }
    }
  };

  const samplePrompts = [
    { label: 'Calculate VAT for €150 (DE)', text: 'Calculate VAT for €150.00 in Germany (DE)' },
    { label: 'Refund Order ORD-5542 ($89.50)', text: 'Process refund for order ORD-5542 for $89.50' },
    { label: 'Check EU Refund Policy', text: 'What is our policy on EU VAT exemptions?' },
  ];

  return (
    <div className="flex flex-col h-[calc(100vh-14rem)] bg-zinc-900/30 border border-zinc-800/70 rounded-xl overflow-hidden">
      {/* Top Header */}
      <div className="border-b border-zinc-800/70 px-4 py-2.5 flex flex-wrap items-center justify-between gap-3 bg-zinc-900/40">
        <div className="flex items-center space-x-2.5">
          <div className="w-7 h-7 rounded-lg bg-zinc-800 border border-zinc-700/60 flex items-center justify-center text-zinc-300">
            <Bot className="w-3.5 h-3.5" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-zinc-100 font-mono">{agentName}</span>
              <span className="text-[10px] font-mono text-zinc-500">
                {sessionId}
              </span>
              <button
                onClick={handleNewSession}
                className="text-[10px] text-zinc-400 hover:text-zinc-200 underline"
              >
                New
              </button>
            </div>
          </div>
        </div>

        {/* Controls: Mode Toggle & Clear */}
        <div className="flex items-center space-x-2">
          <div className="flex items-center bg-zinc-950 p-0.5 rounded-lg border border-zinc-800/70 text-xs">
            <button
              onClick={() => setStreamingMode(true)}
              className={cn(
                'flex items-center gap-1 px-2.5 py-1 rounded text-[11px] font-medium transition',
                streamingMode ? 'bg-zinc-800 text-zinc-100 shadow-xs' : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              <Radio className="w-3 h-3" />
              Stream
            </button>
            <button
              onClick={() => setStreamingMode(false)}
              className={cn(
                'flex items-center gap-1 px-2.5 py-1 rounded text-[11px] font-medium transition',
                !streamingMode ? 'bg-zinc-800 text-zinc-100 shadow-xs' : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              <Zap className="w-3 h-3" />
              Sync
            </button>
          </div>

          <button
            onClick={handleClearChat}
            className="p-1.5 text-zinc-500 hover:text-zinc-300 hover:bg-zinc-800/60 rounded-md border border-zinc-800/70 transition"
            title="Clear Chat"
          >
            <Trash2 className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>

      {/* Message Feed */}
      <div className="flex-1 overflow-y-auto p-4 space-y-3.5">
        {messages.map((msg) => (
          <div
            key={msg.id}
            className={cn(
              'flex items-start gap-2.5 max-w-2xl group',
              msg.role === 'user' ? 'ml-auto flex-row-reverse' : 'mr-auto'
            )}
          >
            <div
              className={cn(
                'w-6 h-6 rounded-md flex items-center justify-center shrink-0 text-xs mt-0.5',
                msg.role === 'user'
                  ? 'bg-zinc-800 text-zinc-200 border border-zinc-700/60'
                  : 'bg-zinc-900 text-zinc-400 border border-zinc-800'
              )}
            >
              {msg.role === 'user' ? <User className="w-3 h-3" /> : <Bot className="w-3 h-3" />}
            </div>

            <div
              className={cn(
                'rounded-xl px-3.5 py-2.5 text-xs relative leading-relaxed',
                msg.role === 'user'
                  ? 'bg-zinc-800 text-zinc-100 rounded-tr-none'
                  : 'bg-zinc-900/60 border border-zinc-800/70 text-zinc-200 rounded-tl-none'
              )}
            >
              <div className="whitespace-pre-wrap">{msg.content}</div>

              {/* Streaming Cursor */}
              {msg.streaming && (
                <span className="inline-block w-1.5 h-3.5 bg-zinc-300 animate-pulse ml-1 align-middle" />
              )}

              {/* Message Footer */}
              <div className="mt-1.5 pt-1.5 border-t border-zinc-800/50 flex items-center justify-between text-[10px] text-zinc-500 font-mono gap-3">
                <div className="flex items-center gap-2.5">
                  {msg.latencyMs !== undefined && (
                    <span className="flex items-center gap-1">
                      <Clock className="w-2.5 h-2.5" />
                      {msg.latencyMs}ms
                    </span>
                  )}
                  {msg.tokens && (
                    <span className="flex items-center gap-1">
                      <Coins className="w-2.5 h-2.5" />
                      {msg.tokens.total} tokens
                    </span>
                  )}
                </div>

                <button
                  onClick={() => handleCopyMessage(msg.id, msg.content)}
                  className="opacity-0 group-hover:opacity-100 hover:text-zinc-200 transition p-0.5"
                  title="Copy"
                >
                  {copiedId === msg.id ? <Check className="w-2.5 h-2.5 text-zinc-300" /> : <Copy className="w-2.5 h-2.5" />}
                </button>
              </div>
            </div>
          </div>
        ))}
        <div ref={chatEndRef} />
      </div>

      {/* Suggested Quick Prompts */}
      <div className="px-4 py-2 border-t border-zinc-800/50 flex items-center gap-1.5 overflow-x-auto text-[11px] bg-zinc-900/20">
        <span className="text-zinc-500 shrink-0">Ask:</span>
        {samplePrompts.map((p, idx) => (
          <button
            key={idx}
            onClick={() => handleSendMessage(p.text)}
            className="whitespace-nowrap px-2 py-0.5 rounded-md bg-zinc-900/60 hover:bg-zinc-800 border border-zinc-800/60 text-zinc-400 hover:text-zinc-200 transition"
          >
            {p.label}
          </button>
        ))}
      </div>

      {/* Input Form */}
      <div className="p-3 border-t border-zinc-800/70 bg-zinc-900/40">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            handleSendMessage();
          }}
          className="flex items-center gap-2"
        >
          <input
            type="text"
            value={inputPrompt}
            onChange={(e) => setInputPrompt(e.target.value)}
            disabled={isSending}
            placeholder={`Message ${agentName}...`}
            className="flex-1 bg-zinc-950 border border-zinc-800/80 focus:border-zinc-700 rounded-lg px-3 py-2 text-xs text-zinc-100 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400"
          />
          <Button
            variant="primary"
            size="sm"
            type="submit"
            disabled={!inputPrompt.trim() || isSending}
            icon={<Send className="w-3 h-3" />}
          >
            Send
          </Button>
        </form>
      </div>
    </div>
  );
};
