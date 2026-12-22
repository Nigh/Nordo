FROM xianii/android-dev:latest
USER root
RUN sdkmanager "platforms;android-36" "build-tools;36.0.0"
