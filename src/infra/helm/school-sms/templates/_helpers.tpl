{{/* req: S1-T17 — shared names, labels and image references */}}

{{- define "sms.name" -}}
{{- .Chart.Name | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{- define "sms.fullname" -}}
{{- if contains .Chart.Name .Release.Name -}}
{{- .Release.Name | trunc 63 | trimSuffix "-" -}}
{{- else -}}
{{- printf "%s-%s" .Release.Name .Chart.Name | trunc 63 | trimSuffix "-" -}}
{{- end -}}
{{- end -}}

{{- define "sms.labels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version }}
app.kubernetes.io/part-of: {{ include "sms.name" . }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
app.kubernetes.io/version: {{ .Values.global.tag | default .Chart.AppVersion | quote }}
{{- end -}}

{{/* Selector labels for one component: include "sms.selector" (list . "api") */}}
{{- define "sms.selector" -}}
{{- $root := index . 0 -}}
app.kubernetes.io/name: {{ include "sms.name" $root }}-{{ index . 1 }}
app.kubernetes.io/instance: {{ $root.Release.Name }}
{{- end -}}

{{/* Image reference; the tag must be set (CI passes the commit SHA). */}}
{{- define "sms.image" -}}
{{- $root := index . 0 -}}
{{- $tag := required "global.tag is required (commit SHA, never latest)" $root.Values.global.tag -}}
{{- printf "%s/%s:%s" $root.Values.global.registry (index . 1) $tag -}}
{{- end -}}

{{/* Environment shared by api and worker: settings from values + secrets from the existing Secret. */}}
{{- /* Call with (list . "api") or (list . "worker"): the worker issues no tokens and starts no bootstrap admin, so it
     never gets the JWT signing key or the bootstrap password (release review SEC-03). */}}
{{- define "sms.backendEnv" -}}
{{- $root := index . 0 }}{{- $worker := eq (index . 1) "worker" }}
{{- with $root }}
{{- range $k, $v := .Values.config }}
- name: {{ $k }}
  value: {{ $v | quote }}
{{- end }}
{{- $required := list "DB_PASSWORD" "APP_FILES_SIGNING_KEY" "APP_FILES_S3_ACCESS_KEY" "APP_FILES_S3_SECRET_KEY" "APP_CRYPTO_KEYS" }}
{{- if not $worker }}{{- $required = concat $required (list "APP_SECURITY_JWT_PRIVATE_KEY" "APP_SECURITY_JWT_PUBLIC_KEY") }}{{- end }}
{{- range $key := $required }}
- name: {{ $key }}
  valueFrom:
    secretKeyRef:
      name: {{ $root.Values.secrets.existingSecret }}
      key: {{ $key }}
{{- end }}
{{- if .Values.migrations.enabled }}
{{- /* RA-1-04: the migration Job owns the schema; app pods never get the owner password. */}}
- name: SPRING_FLYWAY_ENABLED
  value: "false"
{{- else }}
- name: DB_OWNER_PASSWORD
  valueFrom:
    secretKeyRef:
      name: {{ $root.Values.secrets.existingSecret }}
      key: DB_OWNER_PASSWORD
{{- end }}
{{- $optional := list "REDIS_PASSWORD" "APP_TELEGRAM_BOTS_0_TOKEN" "APP_TELEGRAM_BOTS_0_WEBHOOK_SECRET" "APP_TELEGRAM_BOTS_0_USERNAME" }}
{{- if not $worker }}{{- $optional = concat $optional (list "APP_BOOTSTRAP_ADMIN_USERNAME" "APP_BOOTSTRAP_ADMIN_PASSWORD" "APP_SECURITY_JWT_KEY_ID" "APP_SECURITY_JWT_PREVIOUS_PUBLIC_KEY" "APP_SECURITY_JWT_PREVIOUS_KEY_ID") }}{{- end }}
{{- range $key := $optional }}
- name: {{ $key }}
  valueFrom:
    secretKeyRef:
      name: {{ $root.Values.secrets.existingSecret }}
      key: {{ $key }}
      optional: true
{{- end }}
{{- end }}
{{- end -}}

{{/* Probes on the internal management port (never routed by the ingress, threat model §3). */}}
{{- define "sms.backendProbes" -}}
startupProbe:
  httpGet: { path: /actuator/health/liveness, port: management }
  periodSeconds: 5
  failureThreshold: 60
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: management }
  periodSeconds: 10
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: management }
  periodSeconds: 5
{{- end -}}
