[Setup]
AppId={{A3D85A55-2C63-49DD-9C3B-1C2A3E50B145}
AppName=Tiviate Desktop Preview
AppVersion=0.1.0
DefaultDirName={autopf}\Tiviate Desktop
DefaultGroupName=Tiviate Desktop
OutputDir=output
OutputBaseFilename=Tiviate-Desktop-Setup-x64
ArchitecturesInstallIn64BitMode=x64
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
UninstallDisplayIcon={app}\tiviate-desktop.exe

[Files]
Source: "..\\..\\publish\\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{group}\Tiviate Desktop"; Filename: "{app}\tiviate-desktop.exe"
Name: "{autodesktop}\Tiviate Desktop"; Filename: "{app}\tiviate-desktop.exe"; Tasks: desktopicon

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional icons:"
