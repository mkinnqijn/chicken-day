[Setup]
AppId={{7347B980-2B1A-4930-8DE4-6B1A58AE7359}
AppName=鸡的一日便携版系统集成
AppVersion=1.0.0
AppPublisher=mkinnqijn
DefaultDirName={localappdata}\Programs\ChickenDayPortableShell
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#IntegrationOutput}
OutputBaseFilename=ChickenDay-Register
SetupIconFile=..\src\main\resources\chicken.ico
UninstallDisplayIcon={app}\chicken.ico
ChangesAssociations=yes
WizardStyle=modern
[Languages]
Name: "zhcn"; MessagesFile: "ChineseSimplified.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"
[Files]
Source: "..\src\main\resources\chicken.ico"; DestDir: "{app}"
Source: "..\src\main\resources\chicken.png"; DestDir: "{app}"
[Icons]
Name: "{autoprograms}\鸡的一日（便携版）"; Filename: "{src}\ChickenDay.exe"; WorkingDir: "{src}"; AppUserModelID: "ChickenDay.Desktop"; AppUserModelToastActivatorCLSID: "2AC8DAB5-35CB-4370-AFC6-3B9700BAEF57"
[INI]
Filename: "{app}\portable.ini"; Section: "Shell"; Key: "Executable"; String: "{src}\ChickenDay.exe"; Flags: uninsdeleteentry uninsdeletesectionifempty
[UninstallDelete]
Type: files; Name: "{app}\portable.ini"
[Registry]
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\ChickenDay.Desktop"; ValueType: string; ValueName: "DisplayName"; ValueData: "鸡的一日"
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\ChickenDay.Desktop"; ValueType: string; ValueName: "IconUri"; ValueData: "{app}\chicken.png"
Root: HKCU; Subkey: "Software\Classes\chickenday"; ValueType: string; ValueName: ""; ValueData: "URL:ChickenDay"
Root: HKCU; Subkey: "Software\Classes\chickenday"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKCU; Subkey: "Software\Classes\chickenday\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{src}\ChickenDay.exe"" ""%1"""
Root: HKCU; Subkey: "Software\Classes\.chickenday\OpenWithProgids"; ValueType: none; ValueName: "ChickenDay.Backup"
Root: HKCU; Subkey: "Software\Classes\ChickenDay.Backup\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{src}\ChickenDay.exe"" ""%1"""
[Code]
function InitializeSetup(): Boolean;
var
  OldCommand, SourceExe, PreviousExe: string;
begin
  SourceExe := ExpandConstant('{src}\ChickenDay.exe');
  Result := FileExists(SourceExe);
  if not Result then begin
    SuppressibleMsgBox('请完整解压便携包，并将本程序与 ChickenDay.exe 放在一起。', mbError, MB_OK, IDOK);
    exit;
  end;
  PreviousExe := GetIniString('Shell', 'Executable', '', ExpandConstant('{localappdata}\Programs\ChickenDayPortableShell\portable.ini'));
  if RegQueryStringValue(HKCU, 'Software\Classes\chickenday\shell\open\command', '', OldCommand) then
    if (CompareText(OldCommand, '"' + SourceExe + '" "%1"') <> 0) and
       ((PreviousExe = '') or (CompareText(OldCommand, '"' + PreviousExe + '" "%1"') <> 0)) then begin
      Result := False;
      SuppressibleMsgBox('系统入口已指向另一份鸡的一日。要将通知点击交给便携版，请先卸载原安装版或移除原系统集成。', mbInformation, MB_OK, IDOK);
    end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  SourceExe, Command, Expected, Key: string;
begin
  if CurUninstallStep <> usUninstall then exit;
  SourceExe := GetIniString('Shell', 'Executable', '', ExpandConstant('{app}\portable.ini'));
  if SourceExe = '' then exit;
  Expected := '"' + SourceExe + '" "%1"';
  Key := 'Software\Classes\chickenday';
  if RegQueryStringValue(HKCU, Key + '\shell\open\command', '', Command) and
     (CompareText(Command, Expected) = 0) then begin
    RegDeleteKeyIncludingSubkeys(HKCU, Key);
    RegDeleteKeyIncludingSubkeys(HKCU, 'Software\Classes\AppUserModelId\ChickenDay.Desktop');
  end;
  Key := 'Software\Classes\ChickenDay.Backup';
  if RegQueryStringValue(HKCU, Key + '\shell\open\command', '', Command) and
     (CompareText(Command, Expected) = 0) then begin
    RegDeleteKeyIncludingSubkeys(HKCU, Key);
    RegDeleteValue(HKCU, 'Software\Classes\.chickenday\OpenWithProgids', 'ChickenDay.Backup');
  end;
  Key := 'Software\Microsoft\Windows\CurrentVersion\Run';
  if RegQueryStringValue(HKCU, Key, 'ChickenDay', Command) and
     (CompareText(Command, '"' + SourceExe + '" --tray') = 0) then
    RegDeleteValue(HKCU, Key, 'ChickenDay');
end;
