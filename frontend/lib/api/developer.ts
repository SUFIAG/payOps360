import { api } from "./client";

export interface ApiKey {
  id: string; name: string; prefix: string; scopes: string[]; createdBy?: string; createdAt: string;
  expiresAt?: string; lastUsedAt?: string; revokedAt?: string; active: boolean;
}
export interface CreatedApiKey { key: ApiKey; secret: string }
export interface WebhookEndpoint {
  id: string; url: string; description?: string; eventTypes: string[]; active: boolean; createdAt: string; updatedAt: string;
}
export interface EndpointWithSecret { endpoint: WebhookEndpoint; secret: string }
export interface WebhookTestResult { success: boolean; statusCode?: number; detail: string }
export interface WebhookDelivery {
  id: string; eventId: string; eventType: string; subjectReference: string; status: "PENDING" | "DELIVERED" | "DEAD";
  attempts: number; lastStatusCode?: number; lastError?: string; createdAt: string; nextAttemptAt: string; deliveredAt?: string;
}
export interface EndpointInput { url: string; description?: string; eventTypes: string[]; active?: boolean }

export const developerApi = {
  keys: () => api<ApiKey[]>("/developer/api-keys"),
  scopes: () => api<string[]>("/developer/api-keys/scopes"),
  createKey: (k: { name: string; scopes: string[]; expiresInDays?: number }) =>
    api<CreatedApiKey>("/developer/api-keys", { method: "POST", body: k }),
  revokeKey: (id: string) => api<boolean>(`/developer/api-keys/${id}`, { method: "DELETE" }),
  endpoints: () => api<WebhookEndpoint[]>("/developer/webhooks"),
  eventTypes: () => api<string[]>("/developer/webhooks/event-types"),
  createEndpoint: (e: EndpointInput) => api<EndpointWithSecret>("/developer/webhooks", { method: "POST", body: e }),
  updateEndpoint: (id: string, e: EndpointInput) => api<WebhookEndpoint>(`/developer/webhooks/${id}`, { method: "PUT", body: e }),
  rotateSecret: (id: string) => api<EndpointWithSecret>(`/developer/webhooks/${id}/rotate-secret`, { method: "POST", body: {} }),
  deleteEndpoint: (id: string) => api<boolean>(`/developer/webhooks/${id}`, { method: "DELETE" }),
  test: (id: string) => api<WebhookTestResult>(`/developer/webhooks/${id}/test`, { method: "POST", body: {} }),
  deliveries: (id: string) => api<WebhookDelivery[]>(`/developer/webhooks/${id}/deliveries`),
  retry: (deliveryId: string) => api<WebhookDelivery>(`/developer/webhooks/deliveries/${deliveryId}/retry`, { method: "POST", body: {} }),
};
