export interface SingleCertificateIssueRequest {
  templateVersionId?: string;
  templateId?: string;
  recipientName: string;
  recipientEmail: string;
  courseName: string;
  issueDate?: string;
  duplicatePolicy?: 'STRICT' | 'EVENT_BASED' | 'PERMISSIVE';
  eventId?: string;
  customFields?: Record<string, string>;
}

export interface CertificateResponse {
  id: string;
  organizationId: string;
  templateVersionId: string;
  batchJobId?: string;
  certificateId: string;
  recipientName: string;
  recipientEmail: string;
  courseName: string;
  issueDate: string;
  status: string;
  verificationUrl: string;
  customFields: Record<string, any>;
  createdAt: string;
}

export interface CertificateVerificationResponse {
  valid: boolean;
  certificateId: string;
  recipientName?: string;
  courseName?: string;
  issueDate?: string;
  organizationName?: string;
  status: string;
  revocationReason?: string;
}

export const certificateApi = {
  issueSingle: async (req: SingleCertificateIssueRequest, token?: string): Promise<CertificateResponse> => {
    const res = await fetch('/api/certificates/issue', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      },
      body: JSON.stringify(req)
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({ error: 'Issuance failed' }));
      throw new Error(err.error || `HTTP ${res.status}`);
    }
    return res.json();
  },

  list: async (token?: string): Promise<CertificateResponse[]> => {
    const res = await fetch('/api/certificates', {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      }
    });
    if (!res.ok) {
      throw new Error(`Failed to list certificates: HTTP ${res.status}`);
    }
    return res.json();
  },

  verifyPublic: async (certId: string): Promise<CertificateVerificationResponse> => {
    const res = await fetch(`/api/v1/verify/${encodeURIComponent(certId)}`);
    if (!res.ok) {
      throw new Error(`Verification query failed: HTTP ${res.status}`);
    }
    return res.json();
  }
};

