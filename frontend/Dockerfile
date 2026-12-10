# syntax=docker/dockerfile:1.7
# PayOps360 web console. Build: docker build --build-arg BACKEND_URL=http://backend:8417 -t payops360-frontend frontend/
# Next.js bakes rewrites into the build, so BACKEND_URL (the API address as seen from
# this container) is a build argument. Use a stable internal DNS name per platform.

FROM node:25-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --ignore-scripts

FROM node:25-alpine AS build
WORKDIR /app
ARG BACKEND_URL=http://backend:8417
ENV BACKEND_URL=${BACKEND_URL} NEXT_TELEMETRY_DISABLED=1 NODE_ENV=production
COPY --from=deps /app/node_modules ./node_modules
COPY . .
RUN npm run build

FROM node:25-alpine
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3417 HOSTNAME=0.0.0.0
RUN addgroup -S -g 10001 payops && adduser -S -u 10001 -G payops payops
COPY --from=build --chown=payops:payops /app/.next/standalone ./
COPY --from=build --chown=payops:payops /app/.next/static ./.next/static
USER 10001:10001
EXPOSE 3417
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:3417/login || exit 1
CMD ["node", "server.js"]
