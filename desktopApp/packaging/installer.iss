#ifndef AppImage
  #define AppImage "..\build\compose\binaries\main\app\ChickenDay"
#endif
#ifndef DistDir
  #define DistDir "..\..\dist\windows"
#endif
[Setup]
AppId={{E845AE34-F86C-42EF-85A7-90FE79869AA1}
AppName=鸡的一日
AppVersion=1.0.0
AppPublisher=mkinnqijn
DefaultDirName={localappdata}\Programs\ChickenDay
DefaultGroupName=鸡的一日
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#DistDir}
OutputBaseFilename=ChickenDay-1.0.0-windows-x64-setup
SetupIconFile=..\src\main\resources\chicken.ico
UninstallDisplayIcon={app}\ChickenDay.exe
Compression=lzma/fast
LZMANumBlockThreads=1
LZMANumFastBytes=32
LZMAUseSeparateProcess=no
SolidCompression=no
WizardStyle=modern
ChangesAssociations=yes
CloseApplications=yes
RestartApplications=no
[Languages]
Name: "zhcn"; MessagesFile: "ChineseSimplified.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"
[Files]
Source: "{#AppImage}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "..\src\main\resources\chicken.png"; DestDir: "{app}"; DestName: "notification.png"; Flags: ignoreversion
[Icons]
Name: "{autoprograms}\鸡的一日"; Filename: "{app}\ChickenDay.exe"; AppUserModelID: "ChickenDay.Desktop"; AppUserModelToastActivatorCLSID: "2AC8DAB5-35CB-4370-AFC6-3B9700BAEF57"
[Registry]
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\ChickenDay.Desktop"; ValueType: string; ValueName: "DisplayName"; ValueData: "鸡的一日"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\ChickenDay.Desktop"; ValueType: string; ValueName: "IconUri"; ValueData: "{app}\notification.png"
Root: HKCU; Subkey: "Software\Classes\chickenday"; ValueType: string; ValueName: ""; ValueData: "URL:ChickenDay"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\chickenday"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKCU; Subkey: "Software\Classes\chickenday\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\ChickenDay.exe"" ""%1"""
Root: HKCU; Subkey: "Software\Classes\.chickenday\OpenWithProgids"; ValueType: none; ValueName: "ChickenDay.Backup"; Flags: uninsdeletevalue
Root: HKCU; Subkey: "Software\Classes\ChickenDay.Backup"; ValueType: string; ValueName: ""; ValueData: "鸡的一日备份"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\ChickenDay.Backup\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\ChickenDay.exe,0"
Root: HKCU; Subkey: "Software\Classes\ChickenDay.Backup\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\ChickenDay.exe"" ""%1"""
[Code]
procedure RequestRunningAppQuit();
var
  ExePath: string;
  ResultCode: Integer;
begin
  ExePath := ExpandConstant('{app}\ChickenDay.exe');
  if FileExists(ExePath) then begin
    if Exec(ExePath, 'quit', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) then
      Sleep(300);
  end;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  RequestRunningAppQuit();
  Result := '';
end;

function InitializeUninstall(): Boolean;
begin
  RequestRunningAppQuit();
  Result := True;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Command: string;
begin
  if CurUninstallStep = usUninstall then begin
    if RegQueryStringValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'ChickenDay', Command) then
      if CompareText(Command, '"' + ExpandConstant('{app}\ChickenDay.exe') + '" --tray') = 0 then
        RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'ChickenDay');
  end;
end;
