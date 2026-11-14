import React, { useState, useEffect, useCallback } from 'react';
import {
  Mail,
  RefreshCw,
  CheckCircle2,
  AlertCircle,
  Clock,
  Ban,
  RotateCcw,
  ChevronLeft,
  ChevronRight,
  Radio
} from 'lucide-react';
import { emailApi, EmailOutboxItem, EmailOutboxPageResponse } from '../api/emailApi';

export const EmailDeliveryDashboard: React.FC = () => {
  const [data, setData] = useState<EmailOutboxPageResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionMessage, setActionMessage] = useState<{ type: 'success' | 'error'; text: string } | null>(null);
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [currentPage, setCurrentPage] = useState<number>(0);
  const [retryingId, setRetryingId] = useState<string | null>(null);
  const [autoRefresh, setAutoRefresh] = useState<boolean>(true);

  const fetchOutbox = useCallback(async (page: number, status: string) => {
    try {
      setLoading(true);
      setError(null);
      const res = await emailApi.getOutbox(page, 15, status);
      setData(res);
    } catch (err: any) {
      setError(err.message || 'Failed to load email outbox records');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchOutbox(currentPage, statusFilter);
  }, [currentPage, statusFilter, fetchOutbox]);

  useEffect(() => {
    if (!autoRefresh) return;
    const interval = setInterval(() => {
      fetchOutbox(currentPage, statusFilter);
    }, 10000);
    return () => clearInterval(interval);
  }, [autoRefresh, currentPage, statusFilter, fetchOutbox]);

  const handleRetry = async (id: string) => {
    try {
      setRetryingId(id);
      setActionMessage(null);
      const res = await emailApi.retryEmail(id);
      setActionMessage({ type: 'success', text: res.message || 'Task rescheduled for immediate retry' });
      await fetchOutbox(currentPage, statusFilter);
    } catch (err: any) {
      setActionMessage({ type: 'error', text: err.message || 'Failed to retry email delivery' });
    } finally {
      setRetryingId(null);
    }
  };

  const handleCancel = async (id: string) => {
    try {
      setRetryingId(id);
      setActionMessage(null);
      const res = await emailApi.cancelEmail(id);
      setActionMessage({ type: 'success', text: res.message || 'Task cancelled' });
      await fetchOutbox(currentPage, statusFilter);
    } catch (err: any) {
      setActionMessage({ type: 'error', text: err.message || 'Failed to cancel email' });
    } finally {
      setRetryingId(null);
    }
  };

  // Metrics calculation
  const items = data?.items || [];
  const sentCount = items.filter((i) => i.status === 'SENT').length;
  const pendingCount = items.filter((i) => i.status === 'PENDING' || i.status === 'DISPATCHING').length;
  const failedCount = items.filter((i) => i.status === 'FAILED').length;

  const renderStatusBadge = (status: EmailOutboxItem['status']) => {
    switch (status) {
      case 'SENT':
        return (
          <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium bg-emerald-100 text-emerald-800 border border-emerald-200">
            <CheckCircle2 className="w-3.5 h-3.5 mr-1 text-emerald-600" />
            Sent
          </span>
        );
      case 'DISPATCHING':
        return (
          <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium bg-blue-100 text-blue-800 border border-blue-200 animate-pulse">
            <Radio className="w-3.5 h-3.5 mr-1 text-blue-600" />
            Dispatching
          </span>
        );
      case 'PENDING':
        return (
          <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium bg-amber-100 text-amber-800 border border-amber-200">
            <Clock className="w-3.5 h-3.5 mr-1 text-amber-600" />
            Pending
          </span>
        );
      case 'FAILED':
        return (
          <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium bg-rose-100 text-rose-800 border border-rose-200">
            <AlertCircle className="w-3.5 h-3.5 mr-1 text-rose-600" />
            Failed
          </span>
        );
      case 'CANCELLED':
        return (
          <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-medium bg-slate-100 text-slate-700 border border-slate-200">
            <Ban className="w-3.5 h-3.5 mr-1 text-slate-500" />
            Cancelled
          </span>
        );
      default:
        return <span>{status}</span>;
    }
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 w-full">
      {/* Header */}
      <div className="flex flex-col md:flex-row md:items-center md:justify-between pb-6 border-b border-slate-200 gap-4">
        <div>
          <div className="flex items-center space-x-2">
            <div className="p-2 bg-indigo-50 text-indigo-600 rounded-lg">
              <Mail className="w-6 h-6" />
            </div>
            <h1 className="text-2xl font-bold tracking-tight text-slate-900">Email Delivery & Transactional Outbox</h1>
          </div>
          <p className="mt-1 text-sm text-slate-500">
            At-least-once delivery engine with Amazon SES v2, exponential backoff, fencing protection, and crash recovery.
          </p>
        </div>

        <div className="flex items-center space-x-3">
          <label className="flex items-center space-x-2 text-xs font-medium text-slate-600 cursor-pointer bg-white px-3 py-1.5 rounded-lg border border-slate-200 shadow-sm">
            <input
              type="checkbox"
              checked={autoRefresh}
              onChange={(e) => setAutoRefresh(e.target.checked)}
              className="rounded text-indigo-600 focus:ring-indigo-500"
            />
            <span>Auto-Refresh (10s)</span>
          </label>
          <button
            onClick={() => fetchOutbox(currentPage, statusFilter)}
            disabled={loading}
            className="inline-flex items-center space-x-1.5 px-3 py-1.5 bg-white border border-slate-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 shadow-sm transition"
          >
            <RefreshCw className={`w-3.5 h-3.5 text-slate-500 ${loading ? 'animate-spin' : ''}`} />
            <span>Refresh</span>
          </button>
        </div>
      </div>

      {/* Action Notification Toast */}
      {actionMessage && (
        <div
          className={`mt-4 p-4 rounded-xl text-sm flex items-center justify-between shadow-sm border ${
            actionMessage.type === 'success'
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
              : 'bg-rose-50 text-rose-800 border-rose-200'
          }`}
        >
          <div className="flex items-center space-x-2">
            {actionMessage.type === 'success' ? (
              <CheckCircle2 className="w-4 h-4 text-emerald-600" />
            ) : (
              <AlertCircle className="w-4 h-4 text-rose-600" />
            )}
            <span>{actionMessage.text}</span>
          </div>
          <button
            onClick={() => setActionMessage(null)}
            className="text-xs font-semibold hover:underline ml-4"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Metric Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4 mt-6">
        <div className="bg-white p-5 rounded-2xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between text-slate-500 text-xs font-medium uppercase tracking-wider">
            <span>Total Enqueued</span>
            <Mail className="w-4 h-4 text-slate-400" />
          </div>
          <div className="mt-2 text-2xl font-bold text-slate-900">{data?.totalItems || 0}</div>
          <p className="mt-1 text-xs text-slate-500">Transactional outbox ledger</p>
        </div>

        <div className="bg-white p-5 rounded-2xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between text-emerald-600 text-xs font-medium uppercase tracking-wider">
            <span>Delivered / Sent</span>
            <CheckCircle2 className="w-4 h-4 text-emerald-500" />
          </div>
          <div className="mt-2 text-2xl font-bold text-emerald-700">{sentCount}</div>
          <p className="mt-1 text-xs text-emerald-600">Dispatched via Amazon SES / SMTP</p>
        </div>

        <div className="bg-white p-5 rounded-2xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between text-amber-600 text-xs font-medium uppercase tracking-wider">
            <span>In Queue / Dispatching</span>
            <Clock className="w-4 h-4 text-amber-500" />
          </div>
          <div className="mt-2 text-2xl font-bold text-amber-700">{pendingCount}</div>
          <p className="mt-1 text-xs text-amber-600">Claimed with fencing tokens</p>
        </div>

        <div className="bg-white p-5 rounded-2xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between text-rose-600 text-xs font-medium uppercase tracking-wider">
            <span>Delivery Failures</span>
            <AlertCircle className="w-4 h-4 text-rose-500" />
          </div>
          <div className="mt-2 text-2xl font-bold text-rose-700">{failedCount}</div>
          <p className="mt-1 text-xs text-rose-600">Exhausted retry threshold</p>
        </div>
      </div>

      {/* Filter Tabs */}
      <div className="mt-8 flex items-center justify-between border-b border-slate-200 pb-3">
        <div className="flex space-x-1 sm:space-x-2">
          {['ALL', 'SENT', 'PENDING', 'DISPATCHING', 'FAILED', 'CANCELLED'].map((tab) => (
            <button
              key={tab}
              onClick={() => {
                setStatusFilter(tab);
                setCurrentPage(0);
              }}
              className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition ${
                statusFilter === tab
                  ? 'bg-indigo-600 text-white shadow-sm'
                  : 'text-slate-600 hover:bg-slate-100'
              }`}
            >
              {tab.charAt(0) + tab.slice(1).toLowerCase()}
            </button>
          ))}
        </div>
        <div className="text-xs text-slate-500">
          Showing page {currentPage + 1} of {data?.totalPages || 1}
        </div>
      </div>

      {/* Outbox Table */}
      <div className="mt-4 bg-white border border-slate-200 rounded-2xl shadow-sm overflow-hidden">
        {loading && !data ? (
          <div className="p-12 text-center text-slate-500 text-sm flex flex-col items-center justify-center space-y-3">
            <RefreshCw className="w-6 h-6 animate-spin text-indigo-600" />
            <span>Loading email delivery ledger...</span>
          </div>
        ) : error ? (
          <div className="p-8 text-center text-rose-600 text-sm">
            <AlertCircle className="w-6 h-6 mx-auto mb-2 text-rose-500" />
            <span>{error}</span>
          </div>
        ) : items.length === 0 ? (
          <div className="p-12 text-center text-slate-500 text-sm">
            <Mail className="w-8 h-8 mx-auto mb-2 text-slate-300" />
            <p className="font-medium text-slate-700">No email records found</p>
            <p className="text-xs text-slate-400 mt-1">Issued certificates will automatically appear in this queue.</p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-slate-500 font-semibold text-xs uppercase tracking-wider">
                <tr>
                  <th className="px-6 py-3.5">Recipient & Certificate</th>
                  <th className="px-6 py-3.5">Delivery Status</th>
                  <th className="px-6 py-3.5">Attempts</th>
                  <th className="px-6 py-3.5">Provider ID / Diagnostics</th>
                  <th className="px-6 py-3.5">Timestamps</th>
                  <th className="px-6 py-3.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {items.map((row) => (
                  <tr key={row.id} className="hover:bg-slate-50/80 transition">
                    <td className="px-6 py-4">
                      <div className="font-semibold text-slate-900">{row.recipientName || 'Recipient'}</div>
                      <div className="text-xs text-slate-500">{row.recipientEmail}</div>
                      <div className="mt-1 font-mono text-xs text-indigo-600 font-medium">
                        {row.certificateCode || row.certificateId.substring(0, 8)}
                      </div>
                    </td>
                    <td className="px-6 py-4 whitespace-nowrap">
                      {renderStatusBadge(row.status)}
                    </td>
                    <td className="px-6 py-4 whitespace-nowrap">
                      <span className="text-xs font-medium text-slate-700">
                        {row.attemptCount} / {row.maxAttempts}
                      </span>
                      {row.attemptCount >= row.maxAttempts && row.status === 'FAILED' && (
                        <div className="text-[11px] text-rose-600 font-semibold">Exhausted</div>
                      )}
                    </td>
                    <td className="px-6 py-4 max-w-xs">
                      {row.providerMessageId && (
                        <div className="font-mono text-xs text-slate-600 truncate" title={row.providerMessageId}>
                          ID: {row.providerMessageId}
                        </div>
                      )}
                      {row.errorMessage && (
                        <div className="text-xs text-rose-600 truncate mt-0.5" title={row.errorMessage}>
                          Error: {row.errorMessage}
                        </div>
                      )}
                      {!row.providerMessageId && !row.errorMessage && (
                        <span className="text-xs text-slate-400">—</span>
                      )}
                    </td>
                    <td className="px-6 py-4 whitespace-nowrap text-xs text-slate-500">
                      <div>Queued: {new Date(row.createdAt).toLocaleDateString()} {new Date(row.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</div>
                      {row.sentAt && (
                        <div className="text-emerald-700">Sent: {new Date(row.sentAt).toLocaleDateString()} {new Date(row.sentAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</div>
                      )}
                      {row.status === 'PENDING' && row.nextAttemptAt && (
                        <div className="text-amber-700">Next: {new Date(row.nextAttemptAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</div>
                      )}
                    </td>
                    <td className="px-6 py-4 whitespace-nowrap text-right">
                      {row.status === 'FAILED' || row.status === 'CANCELLED' ? (
                        <button
                          onClick={() => handleRetry(row.id)}
                          disabled={retryingId === row.id}
                          className="inline-flex items-center space-x-1 px-3 py-1 bg-indigo-50 hover:bg-indigo-100 text-indigo-700 rounded-lg text-xs font-semibold border border-indigo-200 transition shadow-sm disabled:opacity-50"
                        >
                          <RotateCcw className={`w-3 h-3 ${retryingId === row.id ? 'animate-spin' : ''}`} />
                          <span>Retry</span>
                        </button>
                      ) : row.status === 'PENDING' ? (
                        <button
                          onClick={() => handleCancel(row.id)}
                          disabled={retryingId === row.id}
                          className="inline-flex items-center space-x-1 px-3 py-1 bg-slate-50 hover:bg-slate-100 text-slate-600 rounded-lg text-xs font-semibold border border-slate-200 transition shadow-sm disabled:opacity-50"
                        >
                          <Ban className="w-3 h-3 text-slate-500" />
                          <span>Cancel</span>
                        </button>
                      ) : (
                        <span className="text-xs text-slate-400">—</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {/* Pagination Footer */}
        {data && data.totalPages > 1 && (
          <div className="px-6 py-4 border-t border-slate-200 bg-slate-50 flex items-center justify-between">
            <button
              onClick={() => setCurrentPage((p) => Math.max(0, p - 1))}
              disabled={currentPage === 0 || loading}
              className="inline-flex items-center space-x-1 px-3 py-1.5 border border-slate-200 rounded-lg text-xs font-medium text-slate-600 hover:bg-white disabled:opacity-40"
            >
              <ChevronLeft className="w-3.5 h-3.5" />
              <span>Previous</span>
            </button>
            <span className="text-xs text-slate-500">
              Page {currentPage + 1} of {data.totalPages} ({data.totalItems} records)
            </span>
            <button
              onClick={() => setCurrentPage((p) => Math.min(data.totalPages - 1, p + 1))}
              disabled={currentPage >= data.totalPages - 1 || loading}
              className="inline-flex items-center space-x-1 px-3 py-1.5 border border-slate-200 rounded-lg text-xs font-medium text-slate-600 hover:bg-white disabled:opacity-40"
            >
              <span>Next</span>
              <ChevronRight className="w-3.5 h-3.5" />
            </button>
          </div>
        )}
      </div>
    </div>
  );
};
