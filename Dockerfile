FROM --platform=$BUILDPLATFORM node:24-alpine AS web
WORKDIR /web
COPY web/package*.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM --platform=$BUILDPLATFORM golang:1.27.5-alpine AS build
WORKDIR /src
COPY server/go.* ./
RUN go mod download
COPY server/ ./
COPY --from=web /web/dist cmd/nordo/dist
ARG TARGETARCH
RUN mkdir /data && chown 10001:10001 /data && CGO_ENABLED=0 GOARCH=$TARGETARCH go build -tags web -trimpath -ldflags="-s -w" -o /nordo ./cmd/nordo

FROM scratch
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/
COPY --from=build --chown=10001:10001 /data /data
COPY --from=build /nordo /nordo
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s CMD ["/nordo","health"]
ENTRYPOINT ["/nordo"]
