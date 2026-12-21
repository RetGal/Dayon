# Manual testing in the Android emulator:
#   make emulator   creates the virtual device if missing, starts it and waits until it has booted
#   make run        builds, installs and starts the app
#   make assisted   starts the desktop assisted, which connects to the app (after "Start accepting" in the app)
#   make stop       shuts the emulator down

SDK ?= $(or $(ANDROID_HOME),$(shell sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null),$(HOME)/Android/Sdk)
AVD ?= dayon-test
IMAGE ?= system-images;android-35;default;x86_64
PORT ?= 8080
ADB := $(SDK)/platform-tools/adb

.PHONY: emulator run assisted stop

emulator:
	@if [ -z "$$($(SDK)/emulator/emulator -list-avds | grep -x $(AVD))" ]; then \
		yes | $(SDK)/cmdline-tools/latest/bin/sdkmanager --install "$(IMAGE)" >/dev/null; \
		echo no | $(SDK)/cmdline-tools/latest/bin/avdmanager create avd -n $(AVD) -k "$(IMAGE)" -d pixel_6; \
		sed -i 's/^hw.keyboard=no/hw.keyboard=yes/' $(HOME)/.android/avd/$(AVD).avd/config.ini; \
	fi
	@if ! $(ADB) devices | grep -q '^emulator-'; then \
		nohup $(SDK)/emulator/emulator -avd $(AVD) -no-snapshot-save >/dev/null 2>&1 & \
	fi
	$(ADB) wait-for-device shell 'while [ "$$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done'
	$(ADB) forward tcp:$(PORT) tcp:$(PORT)

run:
	./gradlew installDebug
	$(ADB) forward tcp:$(PORT) tcp:$(PORT)
	$(ADB) shell am start -n mpo.dayon.assistant/mpo.dayon.android.MainActivity

# shares and controls this machine's screen
assisted:
	@[ -f ../target/dayon.jar ] || (cd .. && mvn -q package -DskipTests)
	java -jar ../target/dayon.jar ah=127.0.0.1 ap=$(PORT)

stop:
	$(ADB) emu kill
