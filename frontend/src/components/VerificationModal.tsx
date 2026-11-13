import React, { useEffect, useState } from 'react';
import { ShieldCheck, XCircle, CheckCircle2, Building, Calendar, BookOpen, User, X, Loader2 } from 'lucide-react';
import { certificateApi, CertificateVerificationResponse } from '../api/certificateApi';

interface VerificationModalProps {
  certId: string;
  onClose: () => void;
}

export const VerificationModal: React.FC<VerificationModalProps> = ({ certId, onClose }) => {
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<CertificateVerificationResponse | null>(null);

  useEffect(() => {
    let isMounted = true;
    const fetchVerification = async () => {
      setLoading(true);
      setError(null);
      try {
        const res = await certificateApi.verifyPublic(certId);
        if (isMounted) {
          setResult(res);
        }
      } catch (err: any) {
        if (isMounted) {
          setError(err.message || 'Verification lookup failed');
        }
      } finally {
        if (isMounted) {
          setLoading(false);
        }
      }
    };

    fetchVerification();
    return () => {
      isMounted = false;
    };
  }, [certId]);

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4">
      <div className="bg-white rounded-2xl shadow-2xl border border-slate-200 w-full max-w-lg overflow-hidden flex flex-col">
        {/* Header */}
        <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-slate-50">
          <div className="flex items-center space-x-2.5">
            <ShieldCheck className="w-5 h-5 text-indigo-600" />
            <h3 className="font-bold text-slate-900 text-sm">Public Certificate Verification</h3>
          </div>
          <button
            onClick={onClose}
            className="p-1.5 text-slate-400 hover:text-slate-600 rounded-lg hover:bg-slate-200 transition"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Content */}
        <div className="p-6">
          {loading ? (
            <div className="py-12 flex flex-col items-center justify-center space-y-3 text-slate-500">
              <Loader2 className="w-8 h-8 animate-spin text-indigo-600" />
              <p className="text-xs font-medium">Verifying credential against multi-tenant ledger...</p>
            </div>
          ) : error ? (
            <div className="py-8 text-center space-y-3">
              <div className="w-12 h-12 bg-rose-100 text-rose-600 rounded-full flex items-center justify-center mx-auto">
                <XCircle className="w-6 h-6" />
              </div>
              <h4 className="font-bold text-slate-900 text-sm">Verification Failed</h4>
              <p className="text-xs text-slate-500">{error}</p>
            </div>
          ) : result?.valid ? (
            <div className="space-y-4">
              <div className="p-4 bg-emerald-50 border border-emerald-200 rounded-xl flex items-center space-x-3 text-emerald-800">
                <CheckCircle2 className="w-6 h-6 text-emerald-600 shrink-0" />
                <div>
                  <div className="text-xs font-bold uppercase tracking-wider">Authentic Credential</div>
                  <div className="text-[11px] text-emerald-700">This certificate was cryptographically issued and verified.</div>
                </div>
              </div>

              <div className="space-y-2.5 pt-2 text-xs">
                <div className="flex items-center space-x-2 text-slate-600">
                  <User className="w-4 h-4 text-slate-400 shrink-0" />
                  <span className="text-slate-500">Recipient:</span>
                  <span className="font-semibold text-slate-800">{result.recipientName}</span>
                </div>
                <div className="flex items-center space-x-2 text-slate-600">
                  <BookOpen className="w-4 h-4 text-slate-400 shrink-0" />
                  <span className="text-slate-500">Course / Credential:</span>
                  <span className="font-semibold text-slate-800">{result.courseName}</span>
                </div>
                <div className="flex items-center space-x-2 text-slate-600">
                  <Building className="w-4 h-4 text-slate-400 shrink-0" />
                  <span className="text-slate-500">Issuing Organization:</span>
                  <span className="font-semibold text-slate-800">{result.organizationName}</span>
                </div>
                <div className="flex items-center space-x-2 text-slate-600">
                  <Calendar className="w-4 h-4 text-slate-400 shrink-0" />
                  <span className="text-slate-500">Date of Issuance:</span>
                  <span className="font-semibold text-slate-800">{result.issueDate}</span>
                </div>
                <div className="pt-2 font-mono text-[11px] text-slate-400">
                  Certificate Code: <span className="text-slate-700 font-semibold">{result.certificateId}</span>
                </div>
              </div>
            </div>
          ) : (
            <div className="py-8 text-center space-y-3">
              <div className="w-12 h-12 bg-amber-100 text-amber-600 rounded-full flex items-center justify-center mx-auto">
                <XCircle className="w-6 h-6" />
              </div>
              <h4 className="font-bold text-slate-900 text-sm">Certificate Inactive or Revoked</h4>
              <p className="text-xs text-slate-500">
                Status: <span className="font-semibold text-slate-800">{result?.status || 'NOT_FOUND'}</span>
                {result?.revocationReason && ` - ${result.revocationReason}`}
              </p>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};

