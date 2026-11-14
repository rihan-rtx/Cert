import React, { useState } from 'react';
import { UploadCloud, FileSpreadsheet, Send, CheckCircle2, AlertTriangle, Download, RefreshCw, X, ShieldCheck, RotateCcw } from 'lucide-react';
import { batchApi, BatchJobResponse } from '../api/batchApi';
import { certificateApi, CertificateResponse, SingleCertificateIssueRequest } from '../api/certificateApi';

interface IssuanceDashboardProps {
  onClose: () => void;
}

export const IssuanceDashboard: React.FC<IssuanceDashboardProps> = ({ onClose }) => {
  const [activeTab, setActiveTab] = useState<'single' | 'bulk'>('bulk');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  // Single Issuance State
  const [singleForm, setSingleForm] = useState<SingleCertificateIssueRequest>({
    recipientName: '',
    recipientEmail: '',
    courseName: '',
    duplicatePolicy: 'STRICT'
  });
  const [issuedCert, setIssuedCert] = useState<CertificateResponse | null>(null);

  // Bulk Issuance State
  const [file, setFile] = useState<File | null>(null);
  const [courseName, setCourseName] = useState('Professional Certification');
  const [duplicatePolicy, setDuplicatePolicy] = useState<'STRICT' | 'EVENT_BASED' | 'PERMISSIVE'>('STRICT');
  const [activeBatch, setActiveBatch] = useState<BatchJobResponse | null>(null);

  const handleSingleIssue = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      const res = await certificateApi.issueSingle(singleForm);
      setIssuedCert(res);
      setSuccessMsg(`Certificate ${res.certificateId} issued successfully!`);
    } catch (err: any) {
      setError(err.message || 'Issuance failed');
    } finally {
      setLoading(false);
    }
  };

  const handleFileUpload = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!file) {
      setError('Please select a CSV or XLSX file');
      return;
    }

    setError(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      // In production, templateVersionId would be chosen from dropdown or default
      const dummyVersionId = 'a1b3f0a0-649b-4fef-9fd7-9cb9717b76ca';
      const batch = await batchApi.uploadSpreadsheet(
        file,
        dummyVersionId,
        courseName,
        duplicatePolicy
      );
      setActiveBatch(batch);
      setSuccessMsg(`Spreadsheet uploaded! Batch ${batch.id} created with ${batch.totalRecords} tasks.`);
    } catch (err: any) {
      setError(err.message || 'Bulk upload failed');
    } finally {
      setLoading(false);
    }
  };

  const pollBatchStatus = async () => {
    if (!activeBatch) return;
    try {
      const updated = await batchApi.getBatch(activeBatch.id);
      setActiveBatch(updated);
    } catch (err: any) {
      console.error(err);
    }
  };

  const handlePrepareZip = async () => {
    if (!activeBatch) return;
    try {
      setLoading(true);
      const updated = await batchApi.prepareZip(activeBatch.id);
      setActiveBatch(updated);
      setSuccessMsg('24-hour temporary ZIP archive prepared successfully!');
    } catch (err: any) {
      setError(err.message || 'Prepare ZIP failed');
    } finally {
      setLoading(false);
    }
  };

  const handleRetryFailed = async () => {
    if (!activeBatch) return;
    try {
      setLoading(true);
      const res = await batchApi.retryFailedTasks(activeBatch.id);
      setSuccessMsg(`Re-armed ${res.rearmedTasks} failed tasks with priority 20!`);
      await pollBatchStatus();
    } catch (err: any) {
      setError(err.message || 'Retry failed');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4">
      <div className="bg-white rounded-2xl shadow-2xl border border-slate-200 w-full max-w-2xl overflow-hidden flex flex-col max-h-[90vh]">
        {/* Modal Header */}
        <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-slate-50">
          <div className="flex items-center space-x-3">
            <div className="p-2 bg-indigo-600 text-white rounded-lg shadow-sm">
              <UploadCloud className="w-5 h-5" />
            </div>
            <div>
              <h2 className="text-lg font-bold text-slate-900">Certificate Issuance Center</h2>
              <p className="text-xs text-slate-500">Asynchronous batch ingestion & individual credential distribution</p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="p-1.5 text-slate-400 hover:text-slate-600 rounded-lg hover:bg-slate-200 transition"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Tab Selector */}
        <div className="flex border-b border-slate-200 bg-white px-6">
          <button
            onClick={() => setActiveTab('bulk')}
            className={`py-3 px-4 text-sm font-semibold border-b-2 transition ${
              activeTab === 'bulk'
                ? 'border-indigo-600 text-indigo-600'
                : 'border-transparent text-slate-500 hover:text-slate-700'
            }`}
          >
            <span className="flex items-center space-x-2">
              <FileSpreadsheet className="w-4 h-4" />
              <span>Bulk Spreadsheet Upload (CSV/XLSX)</span>
            </span>
          </button>
          <button
            onClick={() => setActiveTab('single')}
            className={`py-3 px-4 text-sm font-semibold border-b-2 transition ${
              activeTab === 'single'
                ? 'border-indigo-600 text-indigo-600'
                : 'border-transparent text-slate-500 hover:text-slate-700'
            }`}
          >
            <span className="flex items-center space-x-2">
              <Send className="w-4 h-4" />
              <span>Issue Single Certificate</span>
            </span>
          </button>
        </div>

        {/* Body Content */}
        <div className="p-6 overflow-y-auto flex-1">
          {error && (
            <div className="mb-4 p-3 bg-rose-50 border border-rose-200 text-rose-700 text-xs rounded-xl flex items-center space-x-2">
              <AlertTriangle className="w-4 h-4 shrink-0" />
              <span>{error}</span>
            </div>
          )}

          {successMsg && (
            <div className="mb-4 p-3 bg-emerald-50 border border-emerald-200 text-emerald-700 text-xs rounded-xl flex items-center space-x-2">
              <CheckCircle2 className="w-4 h-4 shrink-0" />
              <span>{successMsg}</span>
            </div>
          )}

          {activeTab === 'bulk' ? (
            <form onSubmit={handleFileUpload} className="space-y-4">
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">
                  Upload Spreadsheet File (.CSV or .XLSX, max 20MB / 50k rows)
                </label>
                <input
                  type="file"
                  accept=".csv, .xlsx, .xls"
                  onChange={(e) => setFile(e.target.files ? e.target.files[0] : null)}
                  className="block w-full text-xs text-slate-500 file:mr-4 file:py-2 file:px-4 file:rounded-xl file:border-0 file:text-xs file:font-semibold file:bg-indigo-50 file:text-indigo-700 hover:file:bg-indigo-100"
                />
              </div>

              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Course Name</label>
                  <input
                    type="text"
                    value={courseName}
                    onChange={(e) => setCourseName(e.target.value)}
                    className="w-full text-xs p-2.5 rounded-xl border border-slate-300 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                    placeholder="e.g. Stoic Philosophy"
                    required
                  />
                </div>

                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Duplicate Policy</label>
                  <select
                    value={duplicatePolicy}
                    onChange={(e) => setDuplicatePolicy(e.target.value as any)}
                    className="w-full text-xs p-2.5 rounded-xl border border-slate-300 focus:outline-none focus:ring-2 focus:ring-indigo-500 bg-white"
                  >
                    <option value="STRICT">Strict (Org + Email + Course)</option>
                    <option value="EVENT_BASED">Event-Based (Org + Email + Event ID)</option>
                    <option value="PERMISSIVE">Permissive (Always Issue)</option>
                  </select>
                </div>
              </div>

              <button
                type="submit"
                disabled={loading || !file}
                className="w-full bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 text-white font-semibold text-xs py-3 rounded-xl transition shadow-md shadow-indigo-200 flex items-center justify-center space-x-2"
              >
                {loading ? <RefreshCw className="w-4 h-4 animate-spin" /> : <UploadCloud className="w-4 h-4" />}
                <span>{loading ? 'Uploading & Enqueuing Tasks...' : 'Upload & Start Batch Processing'}</span>
              </button>

              {/* Active Batch Progress Card */}
              {activeBatch && (
                <div className="mt-6 p-4 rounded-xl border border-indigo-200 bg-indigo-50/50 space-y-3">
                  <div className="flex items-center justify-between">
                    <div>
                      <span className="text-xs font-bold text-slate-800">Batch Job: {activeBatch.id}</span>
                      <div className="text-[11px] text-slate-500">Status: <span className="font-semibold text-indigo-700">{activeBatch.status}</span></div>
                    </div>
                    <button
                      type="button"
                      onClick={pollBatchStatus}
                      className="p-1.5 text-indigo-600 hover:bg-indigo-100 rounded-lg transition"
                      title="Refresh status"
                    >
                      <RefreshCw className="w-4 h-4" />
                    </button>
                  </div>

                  <div className="grid grid-cols-4 gap-2 text-center">
                    <div className="p-2 bg-white rounded-lg border border-slate-200">
                      <div className="text-xs text-slate-500">Total</div>
                      <div className="text-sm font-bold text-slate-800">{activeBatch.totalRecords}</div>
                    </div>
                    <div className="p-2 bg-white rounded-lg border border-slate-200">
                      <div className="text-xs text-slate-500">Processed</div>
                      <div className="text-sm font-bold text-slate-800">{activeBatch.processedRecords}</div>
                    </div>
                    <div className="p-2 bg-white rounded-lg border border-emerald-200">
                      <div className="text-xs text-emerald-600">Success</div>
                      <div className="text-sm font-bold text-emerald-700">{activeBatch.successfulRecords}</div>
                    </div>
                    <div className="p-2 bg-white rounded-lg border border-rose-200">
                      <div className="text-xs text-rose-600">Failed</div>
                      <div className="text-sm font-bold text-rose-700">{activeBatch.failedRecords}</div>
                    </div>
                  </div>

                  {activeBatch.failedRecords > 0 && (
                    <button
                      type="button"
                      onClick={handleRetryFailed}
                      disabled={loading}
                      className="w-full bg-rose-600 hover:bg-rose-700 text-white font-semibold text-xs py-2 rounded-lg transition shadow-sm flex items-center justify-center space-x-1"
                    >
                      <RotateCcw className="w-3.5 h-3.5" />
                      <span>Retry Failed Tasks ({activeBatch.failedRecords})</span>
                    </button>
                  )}

                  {activeBatch.zipExpiresAt && (
                    <div className="text-[11px] text-slate-500 text-center">
                      Pre-generated ZIP expires: <span className="font-semibold text-slate-700">{new Date(activeBatch.zipExpiresAt).toLocaleString()}</span>
                    </div>
                  )}

                  <div className="flex gap-2">
                    <a
                      href={`/api/batches/${activeBatch.id}/zip`}
                      className="flex-1 text-center bg-emerald-600 hover:bg-emerald-700 text-white font-semibold text-xs py-2 rounded-lg transition shadow-sm flex items-center justify-center space-x-1"
                      download
                    >
                      <Download className="w-4 h-4 inline mr-1" />
                      <span>Download Streamed ZIP</span>
                    </a>
                    <button
                      type="button"
                      onClick={handlePrepareZip}
                      disabled={loading}
                      className="px-3 bg-indigo-600 hover:bg-indigo-700 text-white font-semibold text-xs py-2 rounded-lg transition shadow-sm flex items-center justify-center"
                      title="Pre-generate and cache 24h ZIP on server"
                    >
                      <span>Prepare 24h Archive</span>
                    </button>
                  </div>
                </div>
              )}
            </form>
          ) : (
            <form onSubmit={handleSingleIssue} className="space-y-4">
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Recipient Full Name</label>
                <input
                  type="text"
                  value={singleForm.recipientName}
                  onChange={(e) => setSingleForm({ ...singleForm, recipientName: e.target.value })}
                  placeholder="e.g. John Doe"
                  className="w-full text-xs p-2.5 rounded-xl border border-slate-300 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Recipient Email</label>
                <input
                  type="email"
                  value={singleForm.recipientEmail}
                  onChange={(e) => setSingleForm({ ...singleForm, recipientEmail: e.target.value })}
                  placeholder="e.g. john.doe@example.com"
                  className="w-full text-xs p-2.5 rounded-xl border border-slate-300 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Course / Credential Title</label>
                <input
                  type="text"
                  value={singleForm.courseName}
                  onChange={(e) => setSingleForm({ ...singleForm, courseName: e.target.value })}
                  placeholder="e.g. Advanced System Architecture"
                  className="w-full text-xs p-2.5 rounded-xl border border-slate-300 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <button
                type="submit"
                disabled={loading}
                className="w-full bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 text-white font-semibold text-xs py-3 rounded-xl transition shadow-md shadow-indigo-200 flex items-center justify-center space-x-2"
              >
                {loading ? <RefreshCw className="w-4 h-4 animate-spin" /> : <Send className="w-4 h-4" />}
                <span>{loading ? 'Issuing Certificate...' : 'Issue Single Certificate'}</span>
              </button>

              {issuedCert && (
                <div className="mt-4 p-4 rounded-xl border border-emerald-200 bg-emerald-50/50 space-y-2 text-xs">
                  <div className="font-bold text-emerald-800 flex items-center space-x-1.5">
                    <ShieldCheck className="w-4 h-4 text-emerald-600" />
                    <span>Certificate ID: {issuedCert.certificateId}</span>
                  </div>
                  <div className="text-slate-600">Recipient: <span className="font-semibold text-slate-800">{issuedCert.recipientName} ({issuedCert.recipientEmail})</span></div>
                  <div className="text-slate-600">Verification Link: <a href={issuedCert.verificationUrl} target="_blank" rel="noreferrer" className="text-indigo-600 underline font-mono text-[11px]">{issuedCert.verificationUrl}</a></div>
                  <div className="pt-2">
                    <a
                      href={`/api/certificates/${issuedCert.id}/download`}
                      className="inline-flex items-center space-x-1 bg-emerald-600 hover:bg-emerald-700 text-white font-semibold px-3 py-1.5 rounded-lg transition"
                      download
                    >
                      <Download className="w-3.5 h-3.5" />
                      <span>Download Rendered PDF</span>
                    </a>
                  </div>
                </div>
              )}
            </form>
          )}
        </div>
      </div>
    </div>
  );
};

