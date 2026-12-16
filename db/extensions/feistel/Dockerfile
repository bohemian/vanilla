FROM postgres:16-alpine
RUN apk add --no-cache g++ make
WORKDIR /build
COPY feistel.cpp Makefile ./
RUN make feistel.so && cp feistel.so "$(pg_config --pkglibdir)/"
