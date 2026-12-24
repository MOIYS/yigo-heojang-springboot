# syntax=docker/dockerfile:1
FROM node:24.24.0-bookworm-slim AS build
WORKDIR /build

COPY package.json package-lock.json ./
RUN npm ci

COPY index.html vite.config.js ./
COPY public/ ./public/
COPY src/ ./src/

ARG VITE_API_BASE_URL=""
RUN npm run build

FROM nginx:1.30.9-alpine
LABEL org.opencontainers.image.source="https://github.com/MOIYS/yigo-heojang-springboot"
COPY --from=build /build/dist/ /usr/share/nginx/html/
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
