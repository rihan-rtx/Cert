export interface EmailOutboxItem {
  id: string;
  organizationId: string;
  certificateId: string;
  certificateCode: string;
  recipientName: string;
  recipientEmail: string;
  senderIdentity: string;
  status: 'PENDING' | 'DISPATCHING' | 'SENT' | 'FAILED' | 'CANCELLED';
  providerMessageId?: string;
  attemptCount: number;
  maxAttempts: number;
  errorMessage?: string;
  sentAt?: string;
  nextAttemptAt?: string;
  createdAt: string;
}

export interface EmailOutboxPageResponse {
  items: EmailOutboxItem[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

const getAuthHeaders = (): HeadersInit => {
  const token = localStorage.getItem('token');
  return {
    'Content-Type': 'application/json',
    ...(token ? { Authorization: `Bearer ${token}` } : {})
  };
};

export const emailApi = {
  getOutbox: async (page = 0, size = 20, status = 'ALL'): Promise<EmailOutboxPageResponse> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
      ...(status && status !== 'ALL' ? { status } : {})
    });

    const response = await fetch(`/api/emails/outbox?${params.toString()}`, {
      method: 'GET',
      headers: getAuthHeaders()
    });

    if (!response.ok) {
      throw new Error(`Failed to fetch email outbox: ${response.statusText}`);
    }

    return response.json();
  },

  retryEmail: async (id: string): Promise<{ status: string; message: string }> => {
    const response = await fetch(`/api/emails/outbox/${id}/retry`, {
      method: 'POST',
      headers: getAuthHeaders()
    });

    if (!response.ok) {
      const err = await response.json().catch(() => ({}));
      throw new Error(err.message || 'Failed to retry email delivery');
    }

    return response.json();
  },

  cancelEmail: async (id: string): Promise<{ status: string; message: string }> => {
    const response = await fetch(`/api/emails/outbox/${id}/cancel`, {
      method: 'POST',
      headers: getAuthHeaders()
    });

    if (!response.ok) {
      const err = await response.json().catch(() => ({}));
      throw new Error(err.message || 'Failed to cancel email delivery');
    }

    return response.json();
  }
};
