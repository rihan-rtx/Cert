export interface BatchJobResponse {
  id: string;
  organizationId: string;
  templateVersionId: string;
  status: 'QUEUED' | 'PROCESSING' | 'COMPLETED' | 'FAILED' | 'PARTIAL_FAILURE';
  totalRecords: number;
  processedRecords: number;
  successfulRecords: number;
  failedRecords: number;
  zipFileUrl?: string;
  zipExpiresAt?: string;
  createdAt: string;
}

export const batchApi = {
  uploadSpreadsheet: async (
    file: File,
    templateVersionId: string,
    defaultCourseName: string,
    duplicatePolicy: 'STRICT' | 'EVENT_BASED' | 'PERMISSIVE',
    token?: string
  ): Promise<BatchJobResponse> => {
    const formData = new FormData();
    formData.append('file', file);
    formData.append('templateVersionId', templateVersionId);
    formData.append('defaultCourseName', defaultCourseName);
    formData.append('duplicatePolicy', duplicatePolicy);

    const res = await fetch('/api/batches/upload', {
      method: 'POST',
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      },
      body: formData
    });

    if (!res.ok) {
      const err = await res.json().catch(() => ({ error: 'Batch upload failed' }));
      throw new Error(err.error || `HTTP ${res.status}`);
    }
    return res.json();
  },

  listBatches: async (token?: string): Promise<BatchJobResponse[]> => {
    const res = await fetch('/api/batches', {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      }
    });
    if (!res.ok) {
      throw new Error(`Failed to list batches: HTTP ${res.status}`);
    }
    return res.json();
  },

  getBatch: async (batchId: string, token?: string): Promise<BatchJobResponse> => {
    const res = await fetch(`/api/batches/${encodeURIComponent(batchId)}`, {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      }
    });
    if (!res.ok) {
      throw new Error(`Failed to get batch: HTTP ${res.status}`);
    }
    return res.json();
  },

  triggerProcessNow: async (token?: string): Promise<number> => {
    const res = await fetch('/api/batches/process-now', {
      method: 'POST',
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      }
    });
    if (!res.ok) {
      throw new Error(`Trigger queue failed: HTTP ${res.status}`);
    }
    return res.json();
  }
};

