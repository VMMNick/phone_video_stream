; PhoneStream for OBS: one-file installer (PhoneStream-Setup.exe).
; Built by build-windows.ps1 with NSIS:  makensis /DVERSION=0.4.0 /DSOURCE_DIR=<folder with bin\ and data\> /DOUT_FILE=<exe>
; Installs the plugin for all users, opens UDP 9001 for phone discovery and registers an uninstaller
; in Settings -> Apps.

Unicode true
!include "MUI2.nsh"
!include "LogicLib.nsh"
!include "x64.nsh"

!ifndef VERSION
  !define VERSION "0.0.0"
!endif
!ifndef SOURCE_DIR
  !define SOURCE_DIR "..\release\PhoneStream-OBS\phonestream"
!endif
!ifndef OUT_FILE
  !define OUT_FILE "..\release\PhoneStream-Setup.exe"
!endif

!define PRODUCT "PhoneStream for OBS"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\PhoneStreamOBS"
!define FIREWALL_RULE "PhoneStream for OBS (phone discovery)"

Name "${PRODUCT} ${VERSION}"
OutFile "${OUT_FILE}"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
ShowInstDetails show
ShowUninstDetails show

VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=0 "ProductName" "${PRODUCT}"
VIAddVersionKey /LANG=0 "ProductVersion" "${VERSION}"
VIAddVersionKey /LANG=0 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=0 "FileDescription" "${PRODUCT} installer"
VIAddVersionKey /LANG=0 "CompanyName" "VMMNick"
VIAddVersionKey /LANG=0 "LegalCopyright" "GPL-2.0"

!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_TEXT "$(FinishText)"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "Ukrainian"
!insertmacro MUI_LANGUAGE "English"

LangString ObsRunning ${LANG_UKRAINIAN} "Закрийте OBS Studio, а потім натисніть «Повтор»."
LangString ObsRunning ${LANG_ENGLISH} "Close OBS Studio, then press Retry."
LangString NoObs ${LANG_UKRAINIAN} "OBS Studio не знайдено. Плагін буде встановлено, а запрацює він після встановлення OBS Studio 31 або новішої."
LangString NoObs ${LANG_ENGLISH} "OBS Studio was not found. The plugin will be installed and will work once OBS Studio 31 or newer is installed."
LangString NeedX64 ${LANG_UKRAINIAN} "Потрібна 64-бітна Windows."
LangString NeedX64 ${LANG_ENGLISH} "64-bit Windows is required."
LangString FinishText ${LANG_UKRAINIAN} "Готово. Відкрийте OBS Studio: Джерела → + → «Камера телефону (PhoneStream)».$\r$\n$\r$\nВидалити плагін можна в Параметри → Програми."
LangString FinishText ${LANG_ENGLISH} "Done. Open OBS Studio: Sources → + → “Phone Camera (PhoneStream)”.$\r$\n$\r$\nYou can remove it in Settings → Apps."

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "$(NeedX64)"
    Abort
  ${EndIf}
  SetShellVarContext all
  SetRegView 64
  ; OBS loads plugins for all users from %ProgramData%\obs-studio\plugins ($APPDATA in "all" context).
  StrCpy $INSTDIR "$APPDATA\obs-studio\plugins\phonestream"
FunctionEnd

Function un.onInit
  SetShellVarContext all
  SetRegView 64
FunctionEnd

!macro WaitForObsClosed
  check_obs:
    nsExec::ExecToStack 'cmd /c tasklist /FI "IMAGENAME eq obs64.exe" /NH | find /I "obs64.exe"'
    Pop $0
    Pop $1
    ${If} $0 == 0
      MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "$(ObsRunning)" IDRETRY check_obs
      Abort
    ${EndIf}
!macroend

Section "Install"
  !insertmacro WaitForObsClosed

  ${IfNot} ${FileExists} "$PROGRAMFILES64\obs-studio\bin\64bit\obs64.exe"
    MessageBox MB_OK|MB_ICONINFORMATION "$(NoObs)"
  ${EndIf}

  RMDir /r "$INSTDIR"
  SetOutPath "$INSTDIR"
  File /r "${SOURCE_DIR}\*"
  WriteUninstaller "$INSTDIR\uninstall.exe"

  ; Phones announce themselves with UDP broadcasts on port 9001; let OBS receive them.
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${FIREWALL_RULE}"'
  Pop $0
  ${If} ${FileExists} "$PROGRAMFILES64\obs-studio\bin\64bit\obs64.exe"
    nsExec::Exec 'netsh advfirewall firewall add rule name="${FIREWALL_RULE}" dir=in action=allow protocol=UDP localport=9001 program="$PROGRAMFILES64\obs-studio\bin\64bit\obs64.exe" profile=any'
  ${Else}
    nsExec::Exec 'netsh advfirewall firewall add rule name="${FIREWALL_RULE}" dir=in action=allow protocol=UDP localport=9001 profile=any'
  ${EndIf}
  Pop $0

  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayName" "${PRODUCT}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "Publisher" "VMMNick"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "URLInfoAbout" "https://github.com/VMMNick/phone_video_stream"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\uninstall.exe"'
  WriteRegStr HKLM "${UNINSTALL_KEY}" "QuietUninstallString" '"$INSTDIR\uninstall.exe" /S'
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  !insertmacro WaitForObsClosed
  RMDir /r "$INSTDIR"
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${FIREWALL_RULE}"'
  Pop $0
  DeleteRegKey HKLM "${UNINSTALL_KEY}"
SectionEnd
