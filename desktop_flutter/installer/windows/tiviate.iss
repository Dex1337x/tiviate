; Tiviate per-user Windows installer.
; The Flutter release bundle is installed as-is so all runtime DLLs/assets ship.
#define AppName "Tiviate"
#define AppPublisher "Tiviate"
#define AppExeName "tiviate.exe"
#define AppIconFile "..\\..\\upstream\\windows\\runner\\resources\\app_icon.ico"
#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#ifndef AppBuildDir
  #define AppBuildDir "..\\..\\upstream\\build\\windows\\x64\\runner\\Release"
#endif

[Setup]
AppId={{A4F87F9B-6E2C-4D85-9A10-4F4F4D6C9B72}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
DefaultDirName={localappdata}\\Programs\\Tiviate
DefaultGroupName=Tiviate
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
OutputDir=..\\..\\..\\dist
OutputBaseFilename=Tiviate-Setup-{#AppVersion}-x64
ArchitecturesInstallIn64BitMode=x64
ArchitecturesAllowed=x64
UninstallDisplayIcon={app}\\{#AppExeName}
SetupIconFile={#AppIconFile}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=no
UsePreviousAppDir=yes
VersionInfoCompany={#AppPublisher}
VersionInfoDescription=Tiviate IPTV Player Setup
VersionInfoProductName=Tiviate
VersionInfoProductVersion={#AppVersion}

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"; Flags: unchecked

[Files]
Source: "{#AppBuildDir}\\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\\Tiviate"; Filename: "{app}\\{#AppExeName}"; WorkingDir: "{app}"
Name: "{autodesktop}\\Tiviate"; Filename: "{app}\\{#AppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\\{#AppExeName}"; Description: "Launch Tiviate"; Flags: nowait postinstall skipifsilent
