# Payment Orchestrator

A production-grade **multi-provider payment orchestration platform** inspired by [Yuno](https://www.y.uno/), built with **Java 21** and **Spring Boot 3.2**.

The system provides a single, provider-agnostic API that routes transactions through the optimal payment provider using pluggable strategies, with full idempotency guarantees, exponential-backoff retry, and automatic failover.

---

## Table of Contents

1. [Architecture Overview](#1-architecture-overview)
2. [Technology Stack](#2-technology-stack)
3. [Prerequisites](#3-prerequisites)
4. [Quick Start](#4-quick-start)
5. [Configuration Reference](#5-configuration-reference)
6. [API Reference](#6-api-reference)
7. [Running the Application](#7-running-the-application)
8. [Running the Tests](#8-running-the-tests)
9. [Test Coverage Summary](#9-test-coverage-summary)
10. [Design Patterns](#10-design-patterns)
11. [Redis Key Design](#11-redis-key-design)
12. [Database Schema](#12-database-schema)
13. [Switching to Production Databases](#13-switching-to-production-databases)
14. [Adding a New Payment Provider](#14-adding-a-new-payment-provider)
15. [Adding a New Payment Method](#15-adding-a-new-payment-method)
16. [Troubleshooting](#16-troubleshooting)

---

## 1. Architecture Overview

```
Client Request
      │
      ▼
┌─────────────────────┐
│  PaymentController  │  ← REST API  POST /api/v1/payments
│  (Spring MVC)       │              GET  /api/v1/payments/{id}
└────────┬────────────┘
         │ Idempotency-Key header enforced
         ▼
┌──────────────────────────────┐
│ PaymentOrchestrationEngine   │  ← Idempotency lifecycle owner
│                              │    1. Acquire Redis distributed lock
│                              │    2. Check idempotency store (replay / conflict)
│                              │    3. Save INITIATED record
│                              │    4. Delegate to service
│                              │    5. Mark COMPLETED in Redis
│                              │    6. Release lock (always, in finally)
└────────┬─────────────────────┘
         │
         ▼
┌─────────────────────┐
│   PaymentService    │  ← Business logic, state machine, audit
│   (Transactional)   │    Persists PaymentEntity + PaymentAuditEntity
└────────┬────────────┘
         │
         ▼
┌─────────────────────┐
│   RoutingEngine     │  ← Selects ordered provider list
│                     │    delegates to RoutingStrategyFactory
└────────┬────────────┘
         │
    ┌────┴──────────────────────────────┐
    │  RoutingStrategyFactory           │  ← Factory Pattern
    │  (PaymentMethod → Strategy map)   │
    └────┬──────────┬────────────────────┘
         │          │
         ▼          ▼
  CardRouting   UpiRouting     ← Strategy Pattern (extensible)
  Strategy      Strategy
         │
         ▼
┌─────────────────────┐
│   RetryExecutor     │  ← Retry + Failover
│                     │    Exponential backoff per provider
│                     │    Failover to next on exhaustion
└────────┬────────────┘
         │
    ┌────┴────────────────────────────────────┐
    │           Provider Connectors           │
    ├─────────────┬───────────────────────────┤
    │StripeConn.  │ RazorpayConn.             │  ← Adapter Pattern
    │GooglePayC.  │ PhonePeConn.              │
    └─────────────┴───────────────────────────┘
         │                    │
         ▼                    ▼
┌─────────────────┐  ┌──────────────────────┐
│ PaymentRepo     │  │ RedisIdempotency      │
│ (JPA / H2)      │  │ Service               │
│ PaymentAudit    │  │ (StringRedisTemplate) │
│ Repo            │  └──────────────────────┘
└─────────────────┘
```

### Idempotency Flow (Critical Path)

```
POST /api/v1/payments  +  Idempotency-Key: <uuid>
          │
          ├─ acquireLock(key) ──── fails? ──────────────► 409 Conflict (concurrent in-flight)
          │
          ├─ findExistingRecord(key)
          │       ├─ found + terminal + same fingerprint? ──► return cached response (200 OK)
          │       ├─ found + fingerprint mismatch? ──────────► 409 Conflict (payload changed)
          │       └─ not found → proceed
          │
          ├─ saveRecord(INITIATED)
          ├─ paymentService.createPayment(...)
          ├─ markCompleted(response)
          └─ releaseLock(key)  ←── always in finally block
```

---

## 2. Technology Stack

| Component             | Technology                        |
|-----------------------|-----------------------------------|
| Language              | Java 21 (Records, Switch Expr.)   |
| Framework             | Spring Boot 3.2.5                 |
| REST API              | Spring MVC                        |
| Persistence           | Spring Data JPA + Hibernate       |
| Database (dev)        | H2 In-Memory (PostgreSQL mode)    |
| Database (prod)       | PostgreSQL (drop-in swap)         |
| Idempotency Store     | Redis (Lettuce client)            |
| Embedded Redis (dev)  | `it.ozimov:embedded-redis`        |
| Build Tool            | Maven 3.9+                        |
| Boilerplate           | Lombok                            |
| Serialisation         | Jackson (with JavaTimeModule)     |
| Validation            | Jakarta Bean Validation 3.0       |
| Testing               | JUnit 5, Mockito, AssertJ, MockMvc|

---

## 3. Prerequisites

| Requirement      | Version   | Notes                                         |
|------------------|-----------|-----------------------------------------------|
| **Java JDK**     | 21+       | `java -version` to verify                    |
| **Maven**        | 3.9+      | `mvn -version` to verify                     |
| **Git**          | any       | To clone / manage the repo                   |
| **Redis**        | Optional  | Embedded Redis auto-starts in dev profile     |
| **PostgreSQL**   | Optional  | Only needed for production switch             |

> **Note:** No external Redis or database setup is required to run locally — both are embedded and auto-configured.

---

## 4. Quick Start

### Clone & Build

```bash
# 1. Navigate to the project directory
cd PaymentOrchestrator

# 2. Build the project (skip tests for speed)
mvn clean package -DskipTests

# 3. Run the application
mvn spring-boot:run
```

The server starts on **http://localhost:8080**.

### Make your first payment

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{
    "merchantId": "walmart-us",
    "merchantReference": "ORDER-12345",
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "CARD",
    "paymentDetails": {
      "cardNumber": "4111111111111111",
      "expiryMonth": 12,
      "expiryYear": 2027,
      "cardHolderName": "Jane Doe"
    },
    "customer": {
      "name": "Jane Doe",
      "email": "jane@example.com",
      "phone": "+14155551234"
    }
  }'
```

Expected response (`201 Created`):
```json
{
  "success": true,
  "data": {
    "paymentId": "a3f7b2c1-...",
    "merchantReference": "ORDER-12345",
    "status": "SUCCESS",
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "CARD",
    "processedBy": "STRIPE",
    "providerTransactionId": "stripe_abc123def456",
    "createdAt": "2025-05-30T10:00:00Z",
    "updatedAt": "2025-05-30T10:00:01Z",
    "cachedResponse": false
  },
  "timestamp": "2025-05-30T10:00:01Z"
}
```

---

## 5. Configuration Reference

All settings live in `src/main/resources/application.yml`.

### Idempotency Store

```yaml
payment:
  idempotency:
    ttl-hours: 24              # How long idempotency records are retained in Redis
    lock-ttl-seconds: 30       # Max time a distributed lock is held (prevents orphaned locks)
    key-prefix: "payment:idempotency:"
    lock-prefix: "payment:lock:"
    status-cache-prefix: "payment:status:"
    status-cache-ttl-minutes: 5  # Short TTL for the GET /payments/{id} read cache
```

### Retry / Failover

```yaml
payment:
  retry:
    max-attempts: 3            # Max retries per provider before failing over
    initial-backoff-ms: 300    # Base backoff delay
    exponential-backoff: true  # true = exponential (300, 600, 1200ms); false = fixed
    max-backoff-ms: 5000       # Upper cap on backoff
```

### Routing Priority Lists

```yaml
payment:
  routing:
    card:
      providers:               # Ordered by preference (first = highest priority)
        - STRIPE
        - RAZORPAY
    upi:
      providers:
        - GOOGLE_PAY
        - PHONE_PE
        - RAZORPAY
```

> To change provider priority, simply reorder this list — no code changes needed.

---

## 6. API Reference

### Base URL
```
http://localhost:8080/api/v1
```

### Response Envelope
All responses are wrapped in a standard envelope:
```json
{
  "success": true | false,
  "data":    { ... },       // present on success
  "error":   { ... },       // present on failure
  "timestamp": "ISO-8601"
}
```

---

### POST `/payments` — Create Payment

**Headers:**

| Header            | Required | Description                                         |
|-------------------|----------|-----------------------------------------------------|
| `Content-Type`    | Yes      | `application/json`                                  |
| `Idempotency-Key` | Yes      | Client-generated UUID v4. Re-submitting the same key + payload returns the original response. |

**Request Body:**

```json
{
  "merchantId":        "walmart-us",          // required, max 64 chars
  "merchantReference": "ORDER-12345",         // required, max 128 chars
  "amount":            99.99,                 // required, > 0, max 2 decimal places
  "currency":          "USD",                 // required, ISO 4217 uppercase 3-letter code
  "paymentMethod":     "CARD",               // required: CARD | UPI | WALLET | NET_BANKING
  "preferredProvider": "STRIPE",             // optional: override routing engine
  "paymentDetails": {
    // For CARD:
    "cardNumber":      "4111111111111111",    // tokenised PAN
    "expiryMonth":     12,
    "expiryYear":      2027,
    "cardHolderName":  "Jane Doe",
    // For UPI:
    "upiVpa":          "customer@okicici"    // Virtual Payment Address
  },
  "customer": {                              // optional
    "name":   "Jane Doe",
    "email":  "jane@example.com",
    "phone":  "+14155551234"                 // E.164 format
  },
  "metadata": {                              // optional, pass-through key-value pairs
    "orderId": "ORD-999",
    "storeId": "store-42"
  }
}
```

**Responses:**

| Status | Condition                                    |
|--------|----------------------------------------------|
| `201`  | Payment processed successfully (new)         |
| `200`  | Idempotent replay — same key + payload       |
| `400`  | Validation error or missing header           |
| `409`  | Idempotency key conflict (duplicate key, different payload, or concurrent in-flight) |
| `422`  | No provider available for requested method  |
| `502`  | All providers failed after retries           |

---

**Example — CARD Payment:**

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: a1b2c3d4-e5f6-7890-abcd-ef1234567890" \
  -d '{
    "merchantId": "walmart-us",
    "merchantReference": "ORDER-12345",
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "CARD",
    "paymentDetails": {
      "cardNumber": "4111111111111111",
      "expiryMonth": 12,
      "expiryYear": 2027,
      "cardHolderName": "Jane Doe"
    },
    "customer": {
      "name": "Jane Doe",
      "email": "jane@example.com",
      "phone": "+14155551234"
    },
    "metadata": {
      "storeId": "store-42",
      "channel": "web"
    }
  }'
```

Expected response (`201 Created`):
```json
{
  "success": true,
  "data": {
    "paymentId": "a3f7b2c1-4e5f-6789-abcd-ef1234567890",
    "merchantReference": "ORDER-12345",
    "status": "SUCCESS",
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "CARD",
    "processedBy": "STRIPE",
    "providerTransactionId": "stripe_abc123def456",
    "createdAt": "2025-05-30T10:00:00Z",
    "updatedAt": "2025-05-30T10:00:01Z",
    "idempotencyKey": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
    "cachedResponse": false
  },
  "timestamp": "2025-05-30T10:00:01Z"
}
```

---

**Example — UPI Payment:**

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: b2c3d4e5-f6a7-8901-bcde-f12345678901" \
  -d '{
    "merchantId": "walmart-in",
    "merchantReference": "ORDER-67890",
    "amount": 1500.00,
    "currency": "INR",
    "paymentMethod": "UPI",
    "paymentDetails": {
      "upiVpa": "customer@okicici"
    },
    "customer": {
      "name": "Rahul Sharma",
      "email": "rahul@example.com",
      "phone": "+919876543210"
    }
  }'
```

Expected response (`201 Created`):
```json
{
  "success": true,
  "data": {
    "paymentId": "b4c5d6e7-...",
    "merchantReference": "ORDER-67890",
    "status": "SUCCESS",
    "amount": 1500.00,
    "currency": "INR",
    "paymentMethod": "UPI",
    "processedBy": "GOOGLE_PAY",
    "providerTransactionId": "GPAYA1B2C3D4E5F6G7H8",
    "createdAt": "2025-05-30T10:01:00Z",
    "updatedAt": "2025-05-30T10:01:01Z",
    "cachedResponse": false
  },
  "timestamp": "2025-05-30T10:01:01Z"
}
```

---

**Example — Idempotent Replay (same key, same payload re-submitted):**

```bash
# Re-submit the exact same request with the same Idempotency-Key
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: a1b2c3d4-e5f6-7890-abcd-ef1234567890" \
  -d '{
    "merchantId": "walmart-us",
    "merchantReference": "ORDER-12345",
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "CARD",
    "paymentDetails": {
      "cardNumber": "4111111111111111",
      "expiryMonth": 12,
      "expiryYear": 2027,
      "cardHolderName": "Jane Doe"
    }
  }'
```

Expected response (`200 OK` — replayed from cache):
```json
{
  "success": true,
  "data": {
    "paymentId": "a3f7b2c1-4e5f-6789-abcd-ef1234567890",
    "status": "SUCCESS",
    "cachedResponse": true
  },
  "timestamp": "2025-05-30T10:00:05Z"
}
```

---

**Example — Error: Missing `Idempotency-Key` header (`400 Bad Request`):**

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -d '{ "merchantId": "walmart-us", "amount": 99.99, "currency": "USD", "paymentMethod": "CARD" }'
```

```json
{
  "success": false,
  "error": {
    "code": "MISSING_HEADER",
    "message": "Required request header 'Idempotency-Key' is missing"
  },
  "timestamp": "2025-05-30T10:00:00Z"
}
```

---

**Example — Error: Idempotency Key Conflict (`409 Conflict`):**

```bash
# Same key, but different amount — triggers conflict
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: a1b2c3d4-e5f6-7890-abcd-ef1234567890" \
  -d '{
    "merchantId": "walmart-us",
    "merchantReference": "ORDER-12345",
    "amount": 200.00,
    "currency": "USD",
    "paymentMethod": "CARD",
    "paymentDetails": { "cardNumber": "4111111111111111", "expiryMonth": 12, "expiryYear": 2027 }
  }'
```

```json
{
  "success": false,
  "error": {
    "code": "IDEMPOTENCY_CONFLICT",
    "message": "Idempotency key conflict [a1b2c3d4-...]: This idempotency key was already used with a different request payload"
  },
  "timestamp": "2025-05-30T10:00:02Z"
}
```

---

### GET `/payments/{paymentId}` — Fetch by Payment ID

**Path Parameter:** `paymentId` — the orchestrator-assigned UUID from the create response.

**Responses:**

| Status | Condition                    |
|--------|------------------------------|
| `200`  | Payment found                |
| `404`  | Payment not found            |

**Example:**
```bash
curl http://localhost:8080/api/v1/payments/a3f7b2c1-4e5f-6789-abcd-ef1234567890
```

---

### GET `/payments/merchant/{merchantId}/{reference}` — Fetch by Merchant Reference

Useful when the caller only has the merchant's own order ID.

**Path Parameters:**

| Parameter    | Description                              |
|--------------|------------------------------------------|
| `merchantId` | The merchant identifier                  |
| `reference`  | The merchant's own order/reference ID    |

**Example:**
```bash
curl http://localhost:8080/api/v1/payments/merchant/walmart-us/ORDER-12345
```

---

### Error Response Structure

```json
{
  "success":   false,
  "error": {
    "code":        "PAYMENT_NOT_FOUND",
    "message":     "Payment not found for id: xyz",
    "fieldErrors": ["amount: must be greater than 0"]  // only for validation errors
  },
  "timestamp": "2025-05-30T10:00:00Z"
}
```

**Error Codes:**

| Code                    | HTTP  | Description                                         |
|-------------------------|-------|-----------------------------------------------------|
| `PAYMENT_NOT_FOUND`     | 404   | No payment exists with the given ID / reference     |
| `IDEMPOTENCY_CONFLICT`  | 409   | Key reuse with different payload, or concurrent dupe|
| `NO_PROVIDER_AVAILABLE` | 422   | No healthy provider for the requested method        |
| `ALL_PROVIDERS_FAILED`  | 502   | Retry + failover exhausted all providers            |
| `VALIDATION_ERROR`      | 400   | Bean validation failure on request body             |
| `MISSING_HEADER`        | 400   | Required HTTP header is absent                      |
| `INVALID_REQUEST_BODY`  | 400   | Malformed or unreadable JSON body                   |
| `INTERNAL_ERROR`        | 500   | Unexpected server error                             |

---

## 7. Running the Application

### Option A — Maven (recommended for development)

```bash
cd PaymentOrchestrator

# Compile only
mvn clean compile

# Run
mvn spring-boot:run

# Build executable JAR
mvn clean package

# Run the JAR directly
java -jar target/payment-orchestrator-1.0.0-SNAPSHOT.jar
```

### Option B — IntelliJ IDEA

1. Open the project: **File → Open → select `PaymentOrchestrator` folder**
2. Wait for Maven to import dependencies (bottom progress bar)
3. Navigate to `PaymentOrchestratorApplication.java`
4. Click the green ▶ button next to `main()`

### Verify the Application is Running

```bash
# Health check
curl http://localhost:8080/actuator/health

# Expected output:
# {"status":"UP"}
```

### H2 Console (Database Browser)

While the app is running, open in your browser:
```
http://localhost:8080/h2-console
```

| Field    | Value                                                          |
|----------|----------------------------------------------------------------|
| JDBC URL | `jdbc:h2:mem:paymentdb`                                        |
| Username | `sa`                                                           |
| Password | *(leave blank)*                                                |

You can then run SQL queries, e.g.:
```sql
SELECT * FROM PAYMENTS;
SELECT * FROM PAYMENT_AUDIT ORDER BY CREATED_AT;
```

---

## 8. Running the Tests

### Run All Tests

```bash
mvn test
```

### Run a Specific Test Class

```bash
# Controller tests only
mvn test -Dtest=PaymentControllerTest

# Retry logic tests only
mvn test -Dtest=RetryExecutorTest

# Run all tests in a package
mvn test -Dtest="com.walmart.payment.routing.*"
```

### Run Only Positive or Negative Tests (JUnit 5 tag filtering)

```bash
# Run with verbose output
mvn test -Dsurefire.useFile=false
```

### Generate Test Coverage Report

```bash
mvn verify
# Report will be at: target/site/jacoco/index.html
```

> To enable JaCoCo, add the plugin to `pom.xml` under `<build><plugins>`.

---

## 9. Test Coverage Summary

### Test Files Overview

| Test Class                          | Layer          | Tests | Description                              |
|-------------------------------------|----------------|-------|------------------------------------------|
| `PaymentControllerTest`             | Web / HTTP     | 18    | MockMvc REST endpoint tests              |
| `GlobalExceptionHandlerTest`        | Web / HTTP     | 12    | Exception → HTTP status mapping          |
| `PaymentOrchestrationEngineTest`    | Orchestration  | 8     | Idempotency lifecycle scenarios          |
| `PaymentServiceImplTest`            | Service        | 10    | Business logic and state transitions     |
| `RetryExecutorTest`                 | Retry          | 12    | Retry/failover execution scenarios       |
| `RoutingEngineTest`                 | Routing        | 7     | Routing delegation and error cases       |
| `CardRoutingStrategyTest`           | Routing        | 6     | CARD strategy with health + priority     |
| `UpiRoutingStrategyTest`            | Routing        | 13    | UPI strategy with VPA handle routing     |
| `StripeConnectorTest`               | Provider       | 9     | Stripe connector positive + negative     |
| `ProviderRegistryTest`              | Provider       | 8     | Registry lookup + error handling         |
| `RedisIdempotencyServiceTest`       | Idempotency    | 7     | Redis serialisation + conflict detection |

**Total: ~110 test cases**

---

### Positive Scenarios Covered

#### PaymentController
| # | Scenario                                              | Expected HTTP |
|---|-------------------------------------------------------|---------------|
| 1 | Create valid CARD payment                             | 201 Created   |
| 2 | Create valid UPI payment                             | 201 Created   |
| 3 | Idempotent replay (same key + payload)               | 200 OK        |
| 4 | Create with optional preferredProvider               | 201 Created   |
| 5 | Response contains providerAttempts when present      | 201 Created   |
| 6 | Fetch payment by paymentId                           | 200 OK        |
| 7 | Fetch payment by merchant reference                  | 200 OK        |
| 8 | Response has correct JSON envelope structure         | 200 OK        |
| 9 | Fetch FAILED payment returns FAILED status           | 200 OK        |

#### Retry / Failover
| # | Scenario                                                          |
|---|-------------------------------------------------------------------|
| 1 | Succeeds immediately on first attempt with first provider         |
| 2 | Succeeds on 2nd attempt after 1 transient failure (retry)         |
| 3 | Fails over to 2nd provider on permanent failure from 1st          |
| 4 | Fails over to 2nd provider after 1st exhausts all retries         |
| 5 | Status callback called: PROCESSING → RETRYING → PROCESSING        |
| 6 | All attempt records (including failures) captured in attempt log  |

#### Routing
| # | Scenario                                                         |
|---|------------------------------------------------------------------|
| 1 | CARD method routes to CardRoutingStrategy via factory            |
| 2 | UPI method routes to UpiRoutingStrategy via factory              |
| 3 | VPA handle `@okicici` → GOOGLE_PAY first                         |
| 4 | VPA handle `@ybl` → PHONE_PE first                               |
| 5 | VPA handle `@razorpay` → RAZORPAY first                          |
| 6 | High-value USD amount (≥ $10,000) → STRIPE prioritised for CARD  |
| 7 | Preferred provider moved to front of list when healthy           |

---

### Negative Scenarios Covered

#### PaymentController — Validation
| # | Scenario                                        | Expected HTTP |
|---|-------------------------------------------------|---------------|
| 1 | Missing `Idempotency-Key` header                | 400           |
| 2 | Missing `merchantId`                            | 400           |
| 3 | Missing `merchantReference`                     | 400           |
| 4 | Amount = 0                                      | 400           |
| 5 | Negative amount                                 | 400           |
| 6 | Currency in lowercase (`usd`)                   | 400           |
| 7 | Currency too long (`USDD`)                      | 400           |
| 8 | Missing `paymentMethod`                         | 400           |
| 9 | Invalid UPI VPA (no `@` sign)                   | 400           |
|10 | Invalid customer email format                   | 400           |
|11 | Malformed JSON body                             | 400           |
|12 | Empty request body (`{}`)                       | 400           |

#### PaymentController — Domain Errors
| # | Scenario                                           | Expected HTTP |
|---|----------------------------------------------------|---------------|
| 1 | Fetch unknown paymentId                            | 404           |
| 2 | Fetch unknown merchant reference                   | 404           |
| 3 | Idempotency key conflict (different payload)       | 409           |
| 4 | Concurrent duplicate in-flight                     | 409           |
| 5 | All providers fail after retries                   | 502           |
| 6 | No provider available for payment method           | 422           |

#### Retry / Failover
| # | Scenario                                                              |
|---|-----------------------------------------------------------------------|
| 1 | Single provider exhausts all retries → throws PaymentException        |
| 2 | All providers return permanent failure → throws PaymentException      |
| 3 | All providers exhaust all retries → throws PaymentException           |
| 4 | FAILED status callback invoked when all providers exhausted           |
| 5 | Unexpected connector exception treated as transient → retry           |
| 6 | Failure message lists all attempted provider codes                    |

#### Routing
| # | Scenario                                              |
|---|-------------------------------------------------------|
| 1 | Unsupported payment method → RoutingException         |
| 2 | Strategy returns empty list → RoutingException        |
| 3 | Strategy returns null → RoutingException              |
| 4 | Unhealthy provider excluded from result               |
| 5 | All providers unhealthy → empty list returned         |
| 6 | Unhealthy preferred provider is ignored               |

#### Provider
| # | Scenario                                          |
|---|---------------------------------------------------|
| 1 | Null card number → failure response               |
| 2 | Blank card number → failure response              |
| 3 | Null expiry month → failure response              |
| 4 | Simulated transient error → retryable=true        |
| 5 | Registry: unregistered code → IllegalArgument     |
| 6 | Registry: find unregistered → Optional.empty()    |

---

## 10. Design Patterns

| Pattern               | Class(es)                                           | Purpose                                                    |
|-----------------------|-----------------------------------------------------|------------------------------------------------------------|
| **Strategy**          | `RoutingStrategy`, `CardRoutingStrategy`, `UpiRoutingStrategy` | Encapsulate routing algorithm per payment method; extensible without modification |
| **Factory**           | `RoutingStrategyFactory`                            | Map `PaymentMethod` → `RoutingStrategy` at runtime; zero-config when adding new strategies |
| **Registry / Service Locator** | `ProviderRegistry`                        | Auto-index all `PaymentProvider` beans at startup          |
| **Adapter**           | `StripeConnector`, `RazorpayConnector`, etc.        | Translate provider-specific API into uniform `ProviderResponse` |
| **Template Method**   | `PaymentProvider.isHealthy()`                       | Default health check with connector-specific override      |
| **Repository**        | `PaymentRepository`, `PaymentAuditRepository`       | Decouple persistence from business logic                   |
| **Builder**           | All DTOs, entities, responses                       | Fluent immutable object construction                       |
| **Distributed Lock**  | `RedisIdempotencyService`                           | Prevent race conditions on concurrent same-key requests    |

---

## 11. Redis Key Design

| Key Pattern                           | Type   | Value                     | TTL       | Purpose                              |
|---------------------------------------|--------|---------------------------|-----------|--------------------------------------|
| `payment:idempotency:{key}`           | String | `IdempotencyRecord` JSON  | 24 hours  | At-most-once execution guarantee     |
| `payment:lock:{key}`                  | String | Lock token UUID           | 30 seconds| Prevent concurrent duplicate processing |
| `payment:status:{paymentId}`          | String | `PaymentResponse` JSON    | 5 minutes | Fast read-path cache for GET /payments |

### Why String (JSON) Instead of Redis Hash/Object?

- **Human-readable** — can be inspected directly via `redis-cli GET "payment:idempotency:abc"`
- **Portable** — not bound to Java serialisation version
- **Flexible** — schema can evolve without Redis migration
- **Consistent** — Jackson handles serialisation identically to the REST layer

---

## 12. Database Schema

### `payments` Table

| Column                   | Type           | Notes                                      |
|--------------------------|----------------|--------------------------------------------|
| `payment_id`             | VARCHAR(36) PK | UUID; pre-generated by orchestrator        |
| `merchant_id`            | VARCHAR(64)    |                                            |
| `merchant_reference`     | VARCHAR(128)   |                                            |
| `idempotency_key`        | VARCHAR(128)   | UNIQUE — prevents DB-level duplicates      |
| `amount`                 | DECIMAL(19,2)  |                                            |
| `currency`               | VARCHAR(3)     | ISO 4217                                   |
| `payment_method`         | VARCHAR(32)    | CARD, UPI, etc.                            |
| `status`                 | VARCHAR(32)    | INITIATED → PROCESSING → SUCCESS/FAILED    |
| `processed_by`           | VARCHAR(32)    | Provider code that succeeded               |
| `provider_transaction_id`| VARCHAR(128)   | Provider's own reference                   |
| `status_message`         | VARCHAR(512)   |                                            |
| `attempt_log`            | TEXT           | JSON array of ProviderAttempt records      |
| `created_at`             | TIMESTAMP      | JPA @CreatedDate                           |
| `updated_at`             | TIMESTAMP      | JPA @LastModifiedDate                      |
| `version`                | BIGINT         | Optimistic lock — prevents lost updates    |

### `payment_audit` Table

| Column             | Type        | Notes                                      |
|--------------------|-------------|--------------------------------------------|
| `audit_id`         | BIGINT PK   | Auto-generated                             |
| `payment_id`       | VARCHAR FK  | References `payments.payment_id`           |
| `from_status`      | VARCHAR(32) | Status before transition                   |
| `to_status`        | VARCHAR(32) | Status after transition                    |
| `provider`         | VARCHAR(32) | Nullable                                   |
| `event_description`| VARCHAR(512)|                                            |
| `attempt_number`   | INT         | Nullable                                   |
| `created_at`       | TIMESTAMP   | JPA @CreatedDate — immutable               |

---

## 13. Switching to Production Databases

### PostgreSQL

**Step 1 — `pom.xml`**: Replace H2 with PostgreSQL driver:
```xml
<!-- Remove this: -->
<dependency>
    <groupId>com.h2database</groupId>
    <artifactId>h2</artifactId>
    <scope>runtime</scope>
</dependency>

<!-- Add this: -->
<dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
    <scope>runtime</scope>
</dependency>
```

**Step 2 — `application.yml`**: Update datasource:
```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/paymentdb
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
    driver-class-name: org.postgresql.Driver
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
  jpa:
    database-platform: org.hibernate.dialect.PostgreSQLDialect
    hibernate:
      ddl-auto: validate   # Use Flyway for migrations in production
```

**Step 3** — Remove `EmbeddedRedisConfig.java` or annotate with `@Profile("dev")`.

### External Redis (Production / Staging)

```yaml
spring:
  data:
    redis:
      host: ${REDIS_HOST:my-redis-cluster.example.com}
      port: 6379
      password: ${REDIS_PASSWORD}
      ssl:
        enabled: true
      lettuce:
        pool:
          max-active: 16
          max-idle: 8
```

---

## 14. Adding a New Payment Provider

No changes needed to existing code. Simply:

1. **Create a new connector class** in `provider/` (or a sub-package):
```java
@Component
public class PayUConnector implements PaymentProvider {

    @Override
    public ProviderCode getProviderCode() {
        return ProviderCode.PAY_U;      // add PAY_U to the enum
    }

    @Override
    public ProviderResponse charge(ProviderRequest request) {
        // call PayU API
    }
}
```

2. **Add the code to `ProviderCode` enum**:
```java
PAY_U(Set.of(PaymentMethod.CARD, PaymentMethod.UPI))
```

3. **Add it to the routing config** in `application.yml`:
```yaml
payment:
  routing:
    card:
      providers:
        - STRIPE
        - RAZORPAY
        - PAY_U       # new provider added here
```

Spring auto-registers the bean in `ProviderRegistry`. Done.

---

## 15. Adding a New Payment Method

1. **Add to `PaymentMethod` enum**:
```java
BNPL   // Buy Now Pay Later
```

2. **Create a new routing strategy**:
```java
@Component
public class BnplRoutingStrategy implements RoutingStrategy {
    @Override
    public PaymentMethod getSupportedMethod() { return PaymentMethod.BNPL; }

    @Override
    public List<ProviderCode> selectProviders(RoutingContext context) {
        // BNPL-specific routing logic
    }
}
```

3. **Add routing config**:
```yaml
payment:
  routing:
    bnpl:
      providers:
        - KLARNA
        - AFTERPAY
```

`RoutingStrategyFactory` auto-discovers the new strategy. Done.

---

## 16. Troubleshooting

### Application fails to start — Redis port conflict

**Symptom:**
```
Could not start embedded Redis (port 6379 may already be in use)
```
**Fix:** The app will still start (the warning is non-fatal). Either stop the other Redis instance or change the port:
```yaml
spring:
  data:
    redis:
      port: 6380
```

### H2 Console not loading

**Check:** `spring.h2.console.enabled: true` is set in `application.yml`.
**URL:** `http://localhost:8080/h2-console`
**JDBC URL:** Must be `jdbc:h2:mem:paymentdb` (not `localhost`).

### Tests failing with `NullPointerException` on ObjectMapper

**Cause:** `PaymentServiceImpl` has `ObjectMapper` injected but the test constructs it manually.
**Fix:** Ensure `@BeforeEach` in `PaymentServiceImplTest` constructs `PaymentServiceImpl` with the test `ObjectMapper` instance (already done in the test file).

### `400 Bad Request` on valid currency

**Check:** Currency must be **uppercase** 3-letter ISO 4217 code: `USD`, `INR`, `EUR`.
Lowercase (`usd`) or wrong length (`USDD`) will fail `@Pattern(regexp = "^[A-Z]{3}$")`.

### Idempotency key not replaying

**Check:** The idempotency store TTL is 24 hours. After TTL expiry, a new payment will be processed.
Also ensure the request **payload is identical** (same `merchantId`, `merchantReference`, `amount`, `currency`, `paymentMethod`) — any field difference triggers a 409 conflict.

### Simulating a transient error (for testing retry)

Set `amount` to any value ending in `.13` (e.g., `100.13`). The `StripeConnector` stub will return a transient failure, triggering the retry executor.
