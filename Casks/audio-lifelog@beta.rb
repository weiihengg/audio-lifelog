cask "audio-lifelog@beta" do
  version "0.0.5"
  # Update sha256 when promoting a beta prerelease tag (shasum -a 256 <downloaded.dmg>).
  sha256 :no_check

  url "https://github.com/weiihengg/audio-lifelog/releases/download/v#{version}/Audio-Lifelog.Workstation_#{version}_aarch64.dmg"
  name "Audio-Lifelog Workstation (Beta)"
  desc "Beta channel for Audio-Lifelog Workstation"
  homepage "https://github.com/weiihengg/audio-lifelog"

  depends_on arch: :arm64
  depends_on macos: ">= :ventura"
  conflicts_with cask: "audio-lifelog"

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
