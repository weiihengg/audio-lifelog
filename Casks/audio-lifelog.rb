cask "audio-lifelog" do
  version "0.0.5"
  # Update sha256 when bumping version (shasum -a 256 <downloaded.dmg>).
  sha256 "a9c042f180beef889c9a76bc9bf88b614e6b4f0b7e48f182e7e5f87c24c8a661"

  url "https://github.com/weiihengg/audio-lifelog/releases/download/v#{version}/Audio-Lifelog.Workstation_#{version}_aarch64.dmg"
  name "Audio-Lifelog Workstation"
  desc "Local encrypted Tailscale/LAN receiver for Audio-Lifelog sessions"
  homepage "https://github.com/weiihengg/audio-lifelog"

  depends_on arch: :arm64
  depends_on macos: ">= :ventura"
  conflicts_with cask: "audio-lifelog@beta"

  app "Audio-Lifelog Workstation.app"

  postflight do
    # shortcut: remove quarantine attribute until Developer ID notarization is configured.
    system_command "/usr/bin/xattr",
                   args: ["-cr", "#{appdir}/Audio-Lifelog Workstation.app"],
                   sudo: false
  end

  zap trash: [
    "~/Library/Application Support/audio-lifelog-workstation",
    "~/Lifelog",
  ]
end
