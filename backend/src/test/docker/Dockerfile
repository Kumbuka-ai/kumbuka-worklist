# Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.
# ---------------------------------------------------------------------------
# The image the black-box probes of the conformance kit start
# (settings.Image of src/test/resources/kumbuka-guards.yaml).
#
# The pipeline builds the shipped image after `mvn verify`, and the probes run
# inside verify, so they build their own: from this file, with
# target/quarkus-app as the build context. It is the runtime stage of
# backend/Dockerfile, instruction for instruction, with the named context
# `app` replaced by the build context the probe hands over.
# ProbeImageStageTest holds the two equal, so the probes measure the image
# that ships and not one beside it.
# ---------------------------------------------------------------------------

FROM eclipse-temurin:21-jre-alpine
RUN apk --no-cache upgrade
WORKDIR /app

COPY lib/     /app/lib/
COPY *.jar    /app/
COPY app/     /app/app/
COPY quarkus/ /app/quarkus/

EXPOSE 8080
ENV LANG=en_US.UTF-8 LANGUAGE=en_US:en
USER 1000

ENTRYPOINT ["java", "-jar", "/app/quarkus-run.jar"]
