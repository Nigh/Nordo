FROM xianii/android-dev:latest
USER root
RUN apt-get update && apt-get install -y --no-install-recommends libx11-6 libpulse0 libnss3 libgl1 libxcb1 libasound2t64 && apt-get clean
