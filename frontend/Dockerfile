# syntax=docker/dockerfile:1

ARG NODE_IMAGE=node@sha256:83d923b3c7447fd998cbada9d918d67f64efc7375a104f4ce681f0e8cd496400
ARG NGINX_IMAGE=nginx@sha256:65645c7bb6a0661892a8b03b89d0743208a18dd2f3f17a54ef4b76fb8e2f2a10

FROM ${NODE_IMAGE} AS build

WORKDIR /workspace

ARG VITE_PAYLOAD_CRYPTO_KEY

RUN npm install --global pnpm@12.21.0

COPY frontend/package.json frontend/pnpm-lock.yaml ./
RUN --mount=type=cache,id=pnpm-store,target=/root/.local/share/pnpm/store pnpm install --frozen-lockfile

COPY frontend/ ./
RUN test -n "${VITE_PAYLOAD_CRYPTO_KEY}" && pnpm build

FROM ${NGINX_IMAGE} AS runtime

COPY docker/nginx/nginx.conf /etc/nginx/nginx.conf
COPY docker/nginx/snippets/backend-proxy.inc /etc/nginx/snippets/backend-proxy.inc
COPY docker/nginx/conf.d/deploy.conf /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist /usr/share/nginx/html

EXPOSE 80
