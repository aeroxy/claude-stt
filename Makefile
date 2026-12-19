APP := build/claude-stt.app
SOURCES := $(wildcard Sources/ClaudeSTT/*.swift)

# An ad-hoc signature changes with every build, and macOS would forget its permissions (Microphone, Input Monitoring, auto-paste) each time. A designated requirement that names only the bundle ID keeps them across rebuilds.
REQUIREMENT := designated => identifier "local.claude-stt"

INSTALLED := /Applications/claude-stt.app

.PHONY: build run install icon clean

build: $(APP)

$(APP): $(SOURCES) Resources/Info.plist Resources/AppIcon.icns
	mkdir -p $(APP)/Contents/MacOS $(APP)/Contents/Resources
	swiftc -O -swift-version 5 -target arm64-apple-macos14 $(SOURCES) -o $(APP)/Contents/MacOS/claude-stt
	cp Resources/Info.plist $(APP)/Contents/Info.plist
	cp Resources/AppIcon.icns $(APP)/Contents/Resources/AppIcon.icns
	codesign --force --sign - --identifier local.claude-stt --requirements '=$(REQUIREMENT)' $(APP)
	touch $(APP)

run: build
	pkill -x claude-stt && sleep 0.5 || true
	open $(APP)

install: build
	pkill -x claude-stt && sleep 0.5 || true
	rm -rf $(INSTALLED)
	ditto $(APP) $(INSTALLED)
	open $(INSTALLED)

icon:
	scripts/make-icon.sh

clean:
	rm -rf build
