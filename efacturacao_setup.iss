[Setup]
AppName=Kwanza ERP
AppVersion=2.0
DefaultDirName=C:\KwanzaERP
DefaultGroupName=Kwanza ERP
UninstallDisplayIcon={app}\KwanzaERP.ico
WizardStyle=modern
WizardImageFile=installer_assets\wizard_image.bmp
WizardSmallImageFile=installer_assets\wizard_small_image.bmp
Compression=lzma2
SolidCompression=yes
OutputDir=Output
OutputBaseFilename=KwanzaERP_Setup_v2
AppPublisher=HZ Consultoria | Eng. Sebastiao Mosse (+244 934 068 121)
AppPublisherURL=https://www.hzconsultoria.co.ao
AppSupportURL=https://www.hzconsultoria.co.ao
AppUpdatesURL=https://www.hzconsultoria.co.ao
AppSupportPhone=+244 934 068 121
; Disable specific flags that can trigger false positives in some AVs
DisableProgramGroupPage=yes
DisableDirPage=no
; Metadata to appear more "trusted"
AppCopyright=Copyright (C) 2026 HZ Consultoria - Eng. Sebastiao Mosse
; Mostra informação sobre o criador e a HZ Consultoria no início
InfoBeforeFile=src\main\resources\static\INFO_HZ.txt
SetupIconFile=installer_assets\KwanzaERP.ico
PrivilegesRequired=admin
VersionInfoCompany=HZ Consultoria - Eng. Sebastiao Mosse (+244 934 068 121)
VersionInfoCopyright=Copyright (C) 2026 HZ Consultoria - Sebastiao Mosse
VersionInfoDescription=Kwanza ERP - Sistema de Facturacao Electronica (Criado por Sebastiao Mosse)
VersionInfoProductName=Kwanza ERP
VersionInfoProductVersion=2.0
VersionInfoTextVersion=2.0.0
ArchitecturesInstallIn64BitMode=x64

[Languages]
Name: "portuguese"; MessagesFile: "compiler:Languages\Portuguese.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[Messages]
BeveledLabel=Engenheiro de Software: Sebastiao Mosse | Tel: +244 934 068 121
portuguese.WelcomeLabel1=Bem-vindo ao Assistente de Instalação do [name]
portuguese.FinishedHeadingLabel=Instalação do [name] Concluída
english.WelcomeLabel1=Welcome to the [name] Setup Wizard
english.FinishedHeadingLabel=Completing the [name] Setup Wizard

[Files]
; O WAR do sistema
Source: "target\efacturacao-0.0.1-SNAPSHOT.war"; DestDir: "{app}"; Flags: ignoreversion
; Launcher em Batch
Source: "KwanzaERP.bat"; DestDir: "{app}"; Flags: ignoreversion
Source: "PararERP.bat"; DestDir: "{app}"; Flags: ignoreversion
Source: "installer_assets\KwanzaERP.ico"; DestDir: "{app}"; Flags: ignoreversion
; Manual do Utilizador
Source: "MANUAL_UTILIZADOR.txt"; DestDir: "{app}"; Flags: ignoreversion isreadme
; Embutir o JRE do projeto (Independencia total do sistema do cliente)
Source: "jre\*"; DestDir: "{app}\jre"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\KwanzaERP"; Filename: "{app}\KwanzaERP.bat"; IconFilename: "{app}\KwanzaERP.ico"
Name: "{group}\Parar KwanzaERP"; Filename: "{app}\PararERP.bat"; IconFilename: "{app}\KwanzaERP.ico"
Name: "{commondesktop}\KwanzaERP"; Filename: "{app}\KwanzaERP.bat"; IconFilename: "{app}\KwanzaERP.ico"
Name: "{commondesktop}\Parar KwanzaERP"; Filename: "{app}\PararERP.bat"; IconFilename: "{app}\KwanzaERP.ico"

[Run]
Filename: "{app}\KwanzaERP.bat"; Description: "Lancar Kwanza ERP"; Flags: postinstall nowait
; Adiciona automaticamente a pasta ao Windows Defender para evitar bloqueios
Filename: "powershell.exe"; \
  Parameters: "-ExecutionPolicy Bypass -NoProfile -WindowStyle Hidden -Command ""Add-MpPreference -ExclusionPath '{app}'"""; \
  Flags: runhidden runascurrentuser; \
  StatusMsg: "Otimizando compatibilidade com Antivirus..."

[Code]
var
  AuthorWelcomePanel: TPanel;
  AuthorWelcomeTitle: TNewStaticText;
  AuthorWelcomeDetails: TNewStaticText;
  AuthorFinishPanel: TPanel;
  AuthorFinishTitle: TNewStaticText;
  AuthorFinishDetails: TNewStaticText;

procedure CreateAuthorBanner(ParentPage: TWinControl; TopPos: Integer;
  var PanelRef: TPanel; var TitleRef, DetailsRef: TNewStaticText);
begin
  PanelRef := TPanel.Create(WizardForm);
  PanelRef.Parent := ParentPage;
  PanelRef.Left := WizardForm.WelcomeLabel2.Left;
  PanelRef.Top := TopPos;
  PanelRef.Width := WizardForm.WelcomeLabel2.Width;
  PanelRef.Height := ScaleY(76);
  PanelRef.BevelOuter := bvLowered;
  PanelRef.BevelInner := bvNone;
  PanelRef.Color := $00F8F3EC;

  TitleRef := TNewStaticText.Create(WizardForm);
  TitleRef.Parent := PanelRef;
  TitleRef.Left := ScaleX(12);
  TitleRef.Top := ScaleY(10);
  TitleRef.Width := PanelRef.Width - ScaleX(24);
  TitleRef.Font.Style := [fsBold];
  TitleRef.Font.Size := 9;
  TitleRef.Font.Color := $007A3B0D;
  if ActiveLanguage = 'english' then
    TitleRef.Caption := 'SOFTWARE ENGINEERING & AUTHORSHIP'
  else
    TitleRef.Caption := 'AUTORIA & ENGENHARIA DE SOFTWARE';

  DetailsRef := TNewStaticText.Create(WizardForm);
  DetailsRef.Parent := PanelRef;
  DetailsRef.Left := ScaleX(12);
  DetailsRef.Top := ScaleY(30);
  DetailsRef.Width := PanelRef.Width - ScaleX(24);
  DetailsRef.Height := ScaleY(38);
  DetailsRef.WordWrap := True;
  DetailsRef.Font.Size := 9;
  DetailsRef.Font.Color := $00222222;
  if ActiveLanguage = 'english' then
    DetailsRef.Caption :=
      'Created by: Sebastiao Mosse (Software Engineer)' + #13#10 +
      'Phone / WhatsApp: +244 934 068 121'
  else
    DetailsRef.Caption :=
      'Criado por: Sebastiao Mosse (Engenheiro de Software)' + #13#10 +
      'Telefone / WhatsApp: +244 934 068 121';
end;

procedure InitializeWizard;
begin
  CreateAuthorBanner(
    WizardForm.WelcomePage,
    WizardForm.WelcomePage.ClientHeight - ScaleY(96),
    AuthorWelcomePanel, AuthorWelcomeTitle, AuthorWelcomeDetails
  );

  CreateAuthorBanner(
    WizardForm.FinishedPage,
    WizardForm.FinishedPage.ClientHeight - ScaleY(110),
    AuthorFinishPanel, AuthorFinishTitle, AuthorFinishDetails
  );
end;

function UpdateReadyMemo(Space, NewLine, MemoUserInfoInfo, MemoDirInfo, MemoTypeInfo,
  MemoComponentsInfo, MemoGroupInfo, MemoTasksInfo: String): String;
var
  S: String;
begin
  S := '';
  if ActiveLanguage = 'english' then
    S := S + 'Software Engineer (Creator):' + NewLine +
             Space + 'Sebastiao Mosse' + NewLine +
             Space + 'Phone / WhatsApp: +244 934 068 121' + NewLine + NewLine
  else
    S := S + 'Engenheiro de Software (Criador do Sistema):' + NewLine +
             Space + 'Sebastiao Mosse' + NewLine +
             Space + 'Telefone / WhatsApp: +244 934 068 121' + NewLine + NewLine;

  if MemoUserInfoInfo <> '' then
    S := S + MemoUserInfoInfo + NewLine + NewLine;
  if MemoDirInfo <> '' then
    S := S + MemoDirInfo + NewLine + NewLine;
  if MemoTypeInfo <> '' then
    S := S + MemoTypeInfo + NewLine + NewLine;
  if MemoComponentsInfo <> '' then
    S := S + MemoComponentsInfo + NewLine + NewLine;
  if MemoGroupInfo <> '' then
    S := S + MemoGroupInfo + NewLine + NewLine;
  if MemoTasksInfo <> '' then
    S := S + MemoTasksInfo + NewLine;

  Result := S;
end;
