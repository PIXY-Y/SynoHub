using System;
using System.Collections;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;

namespace SynoHubConnect
{
    internal sealed class ConnectorSettings
    {
        public string RawInput = "";
        public string RouteStrategy = "auto"; // auto | lan | easytier
        public bool UseTunMode = false;
        public bool AutoOpenDsm = true;
        public bool IsEnglish = false;

        private static string FilePath()
        {
            string dir = System.IO.Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SynoHubConnect");
            Directory.CreateDirectory(dir);
            return System.IO.Path.Combine(dir, "settings.json");
        }

        public static ConnectorSettings Load()
        {
            try
            {
                string path = FilePath();
                if (!File.Exists(path)) return new ConnectorSettings();
                string json = File.ReadAllText(path, Encoding.UTF8);
                JavaScriptSerializer ser = new JavaScriptSerializer();
                Dictionary<string, object> dict = ser.Deserialize<Dictionary<string, object>>(json);
                ConnectorSettings s = new ConnectorSettings();
                if (dict != null)
                {
                    object v;
                    if (dict.TryGetValue("rawInput", out v) && v is string) s.RawInput = (string)v;
                    if (dict.TryGetValue("routeStrategy", out v) && v is string)
                    {
                        string rs = ((string)v).Trim().ToLowerInvariant();
                        if (rs == "auto" || rs == "lan" || rs == "easytier") s.RouteStrategy = rs;
                    }
                    if (dict.TryGetValue("useTunMode", out v) && v is bool) s.UseTunMode = (bool)v;
                    if (dict.TryGetValue("autoOpenDsm", out v) && v is bool) s.AutoOpenDsm = (bool)v;
                    if (dict.TryGetValue("isEnglish", out v) && v is bool) s.IsEnglish = (bool)v;
                }
                return s;
            }
            catch
            {
                return new ConnectorSettings();
            }
        }

        public void Save()
        {
            try
            {
                Dictionary<string, object> dict = new Dictionary<string, object>();
                dict["rawInput"] = RawInput ?? "";
                dict["routeStrategy"] = RouteStrategy ?? "auto";
                dict["useTunMode"] = UseTunMode;
                dict["autoOpenDsm"] = AutoOpenDsm;
                dict["isEnglish"] = IsEnglish;
                JavaScriptSerializer ser = new JavaScriptSerializer();
                File.WriteAllText(FilePath(), ser.Serialize(dict), Encoding.UTF8);
            }
            catch
            {
            }
        }
    }

    internal sealed class ProcessJobGuard : IDisposable
    {
        private IntPtr _jobHandle;

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
        private static extern IntPtr CreateJobObject(IntPtr lpJobAttributes, string lpName);

        [DllImport("kernel32.dll")]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool SetInformationJobObject(
            IntPtr hJob, int infoType, IntPtr lpJobObjectInfo, uint cbJobObjectInfoLength);

        [DllImport("kernel32.dll", SetLastError = true)]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);

        [DllImport("kernel32.dll", SetLastError = true)]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool CloseHandle(IntPtr hObject);

        [StructLayout(LayoutKind.Sequential)]
        private struct JOBOBJECT_BASIC_LIMIT_INFORMATION
        {
            public long PerProcessUserTimeLimit;
            public long PerJobUserTimeLimit;
            public uint LimitFlags;
            public UIntPtr MinimumWorkingSetSize;
            public UIntPtr MaximumWorkingSetSize;
            public uint ActiveProcessLimit;
            public UIntPtr Affinity;
            public uint PriorityClass;
            public uint SchedulingClass;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct IO_COUNTERS
        {
            public ulong ReadOperationCount;
            public ulong WriteOperationCount;
            public ulong OtherOperationCount;
            public ulong ReadTransferCount;
            public ulong WriteTransferCount;
            public ulong OtherTransferCount;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct JOBOBJECT_EXTENDED_LIMIT_INFORMATION
        {
            public JOBOBJECT_BASIC_LIMIT_INFORMATION BasicLimitInformation;
            public IO_COUNTERS IoInfo;
            public UIntPtr ProcessMemoryLimit;
            public UIntPtr JobMemoryLimit;
            public UIntPtr PeakProcessMemoryUsed;
            public UIntPtr PeakJobMemoryUsed;
        }

        public ProcessJobGuard()
        {
            _jobHandle = CreateJobObject(IntPtr.Zero, null);
            if (_jobHandle == IntPtr.Zero) return;

            JOBOBJECT_EXTENDED_LIMIT_INFORMATION info = new JOBOBJECT_EXTENDED_LIMIT_INFORMATION();
            info.BasicLimitInformation.LimitFlags = 0x00002000; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
            int len = Marshal.SizeOf(typeof(JOBOBJECT_EXTENDED_LIMIT_INFORMATION));
            IntPtr ptr = Marshal.AllocHGlobal(len);
            try
            {
                Marshal.StructureToPtr(info, ptr, false);
                SetInformationJobObject(_jobHandle, 9, ptr, (uint)len);
            }
            finally
            {
                Marshal.FreeHGlobal(ptr);
            }
        }

        public void Attach(Process p)
        {
            if (_jobHandle != IntPtr.Zero && p != null && !p.HasExited)
            {
                try { AssignProcessToJobObject(_jobHandle, p.Handle); }
                catch { }
            }
        }

        public void Dispose()
        {
            if (_jobHandle != IntPtr.Zero)
            {
                CloseHandle(_jobHandle);
                _jobHandle = IntPtr.Zero;
            }
        }
    }

    internal sealed class RouteSnapshot
    {
        public string LocalIpv4 = "";
        public string RouteKind = "handshaking"; // handshaking | p2p | relay
        public string RouteProtocol = "";
        public string LatencyMs = "";
        public bool NasPeerOnline = false;
    }

    public sealed class MainWindow : Window
    {
        [DllImport("gdi32.dll")]
        [return: MarshalAs(UnmanagedType.Bool)]
        private static extern bool DeleteObject(IntPtr hObject);

        private readonly ConnectorSettings _settings;
        private readonly ProcessJobGuard _jobGuard = new ProcessJobGuard();
        private readonly DispatcherTimer _pollTimer;
        private readonly List<string> _logs = new List<string>();
        private readonly object _logLock = new object();

        private ParsedShareProfile _parsed;
        private Process _coreProcess;
        private int _activeRpcPort;
        private int _activeLocalPort;
        private bool _activeUseTun;
        private bool _activeLanMode;
        private int _connectionSeq;
        private string _activeRuntimeConfigPath = "";
        private string _activeSecret = "";
        private bool _autoOpenedThisRun;
        private bool _isConnecting;
        private bool _isConnected;
        private bool _pollInFlight;
        private bool _shuttingDown;

        // UI elements
        private TextBlock _titleText;
        private TextBlock _subtitleText;
        private Border _statusBadge;
        private Ellipse _statusDot;
        private TextBlock _statusBadgeText;
        private Button _langButton;

        private TextBlock _inputSectionTitle;
        private TextBox _linkBox;
        private Button _pasteButton;
        private Button _clearButton;
        private Border _parseSummaryBanner;
        private TextBlock _parseSummaryTitle;
        private TextBlock _parseSummaryDetail;

        private TextBlock _modeTitle;
        private RadioButton _strategyAutoRadio;
        private RadioButton _strategyLanRadio;
        private RadioButton _strategyEasyTierRadio;
        private CheckBox _useTunCheck;
        private CheckBox _autoOpenCheck;

        private TextBlock _liveSectionTitle;
        private TextBlock _localIpLabel;
        private TextBlock _localIpValue;
        private TextBlock _routeLabel;
        private TextBlock _routeValue;
        private TextBlock _dsmUrlLabel;
        private TextBlock _dsmUrlValue;
        private Button _copyUrlButton;
        private Button _connectButton;
        private Button _openDsmButton;
        private Button _openLanButton;

        private Expander _logExpander;
        private TextBox _logTextBox;
        private Button _copyLogButton;

        private readonly bool _autoConnectOnLaunch;

        public MainWindow(bool autoConnectOnLaunch)
        {
            _autoConnectOnLaunch = autoConnectOnLaunch;
            _settings = ConnectorSettings.Load();

            Title = "SynoHub 连接器";
            Width = 570;
            Height = 810;
            MinWidth = 480;
            MinHeight = 650;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            Background = CreateBrush("#F6F7F9");

            ImageSource appIcon = LoadSelfIconSource();
            if (appIcon != null) Icon = appIcon;

            BuildUi(appIcon);
            ApplyLocale();

            _linkBox.Text = _settings.RawInput ?? "";
            _strategyAutoRadio.IsChecked = _settings.RouteStrategy == "auto";
            _strategyLanRadio.IsChecked = _settings.RouteStrategy == "lan";
            _strategyEasyTierRadio.IsChecked = _settings.RouteStrategy == "easytier";
            _useTunCheck.IsChecked = _settings.UseTunMode;
            _autoOpenCheck.IsChecked = _settings.AutoOpenDsm;

            ReparseInput();
            UpdateActionButtons();

            _pollTimer = new DispatcherTimer();
            _pollTimer.Interval = TimeSpan.FromSeconds(2);
            _pollTimer.Tick += OnPollTick;

            Closing += OnWindowClosing;
            Loaded += OnWindowLoaded;
        }

        private string Bi(string zh, string en)
        {
            return _settings.IsEnglish ? en : zh;
        }

        private void OnWindowLoaded(object sender, RoutedEventArgs e)
        {
            if (_autoConnectOnLaunch && _parsed != null)
            {
                StartConnection();
            }
        }

        private void OnWindowClosing(object sender, CancelEventArgs e)
        {
            _shuttingDown = true;
            _pollTimer.Stop();
            StopConnection(true);
            _settings.Save();
            _jobGuard.Dispose();
        }

        private void BuildUi(ImageSource appIcon)
        {
            ScrollViewer scroll = new ScrollViewer();
            scroll.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            scroll.Padding = new Thickness(18, 16, 18, 18);

            StackPanel root = new StackPanel();
            root.Orientation = Orientation.Vertical;
            scroll.Content = root;
            Content = scroll;

            // Header bar
            Grid header = new Grid();
            header.Margin = new Thickness(0, 0, 0, 14);
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            Border iconWrap = new Border();
            iconWrap.Width = 44;
            iconWrap.Height = 44;
            iconWrap.CornerRadius = new CornerRadius(12);
            iconWrap.Background = System.Windows.Media.Brushes.White;
            iconWrap.BorderBrush = CreateBrush("#E5E7EB");
            iconWrap.BorderThickness = new Thickness(1);
            iconWrap.Margin = new Thickness(0, 0, 12, 0);
            if (appIcon != null)
            {
                System.Windows.Controls.Image img = new System.Windows.Controls.Image();
                img.Source = appIcon;
                img.Width = 34;
                img.Height = 34;
                RenderOptions.SetBitmapScalingMode(img, BitmapScalingMode.HighQuality);
                iconWrap.Child = img;
            }
            Grid.SetColumn(iconWrap, 0);
            header.Children.Add(iconWrap);

            StackPanel titleCol = new StackPanel();
            titleCol.VerticalAlignment = VerticalAlignment.Center;
            _titleText = new TextBlock();
            _titleText.FontSize = 19;
            _titleText.FontWeight = FontWeights.SemiBold;
            _titleText.Foreground = CreateBrush("#111827");
            _subtitleText = new TextBlock();
            _subtitleText.FontSize = 12;
            _subtitleText.Foreground = CreateBrush("#6B7280");
            _subtitleText.Margin = new Thickness(0, 2, 0, 0);
            titleCol.Children.Add(_titleText);
            titleCol.Children.Add(_subtitleText);
            Grid.SetColumn(titleCol, 1);
            header.Children.Add(titleCol);

            _statusBadge = new Border();
            _statusBadge.CornerRadius = new CornerRadius(999);
            _statusBadge.Padding = new Thickness(10, 5, 10, 5);
            _statusBadge.VerticalAlignment = VerticalAlignment.Center;
            _statusBadge.Margin = new Thickness(8, 0, 8, 0);
            _statusBadge.Background = CreateBrush("#EEF0F4");
            StackPanel badgeRow = new StackPanel { Orientation = Orientation.Horizontal };
            _statusDot = new Ellipse { Width = 8, Height = 8, Fill = CreateBrush("#9CA3AF"), VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 6, 0) };
            _statusBadgeText = new TextBlock { FontSize = 12, FontWeight = FontWeights.SemiBold, Foreground = CreateBrush("#374151"), VerticalAlignment = VerticalAlignment.Center };
            badgeRow.Children.Add(_statusDot);
            badgeRow.Children.Add(_statusBadgeText);
            _statusBadge.Child = badgeRow;
            Grid.SetColumn(_statusBadge, 2);
            header.Children.Add(_statusBadge);

            _langButton = CreatePillButton("中 / EN", false);
            _langButton.Padding = new Thickness(11, 5, 11, 5);
            _langButton.FontSize = 12;
            _langButton.VerticalAlignment = VerticalAlignment.Center;
            _langButton.Click += delegate
            {
                _settings.IsEnglish = !_settings.IsEnglish;
                _settings.Save();
                ApplyLocale();
                ReparseInput();
                UpdateActionButtons();
            };
            Grid.SetColumn(_langButton, 3);
            header.Children.Add(_langButton);

            root.Children.Add(header);

            // Card 1: Share Link / LAN Input & Parsed Info
            StackPanel card1Body = new StackPanel();
            Grid card1Top = new Grid();
            card1Top.Margin = new Thickness(0, 0, 0, 8);
            card1Top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            card1Top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            card1Top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            _inputSectionTitle = new TextBlock { FontSize = 14, FontWeight = FontWeights.SemiBold, Foreground = CreateBrush("#111827"), VerticalAlignment = VerticalAlignment.Center };
            Grid.SetColumn(_inputSectionTitle, 0);
            card1Top.Children.Add(_inputSectionTitle);

            _pasteButton = CreatePillButton("", false);
            _pasteButton.Padding = new Thickness(12, 5, 12, 5);
            _pasteButton.FontSize = 12;
            _pasteButton.Margin = new Thickness(6, 0, 6, 0);
            _pasteButton.Click += delegate
            {
                try
                {
                    if (Clipboard.ContainsText())
                    {
                        _linkBox.Text = Clipboard.GetText();
                    }
                }
                catch { }
            };
            Grid.SetColumn(_pasteButton, 1);
            card1Top.Children.Add(_pasteButton);

            _clearButton = CreatePillButton("", false);
            _clearButton.Padding = new Thickness(12, 5, 12, 5);
            _clearButton.FontSize = 12;
            _clearButton.Click += delegate
            {
                _linkBox.Text = "";
                _settings.RawInput = "";
                _settings.Save();
            };
            Grid.SetColumn(_clearButton, 2);
            card1Top.Children.Add(_clearButton);
            card1Body.Children.Add(card1Top);

            Border inputWrap = new Border();
            inputWrap.CornerRadius = new CornerRadius(12);
            inputWrap.BorderBrush = CreateBrush("#E5E7EB");
            inputWrap.BorderThickness = new Thickness(1);
            inputWrap.Background = CreateBrush("#FAFBFD");
            inputWrap.Padding = new Thickness(8, 6, 8, 6);

            _linkBox = new TextBox();
            _linkBox.AcceptsReturn = true;
            _linkBox.TextWrapping = TextWrapping.Wrap;
            _linkBox.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            _linkBox.Height = 78;
            _linkBox.BorderThickness = new Thickness(0);
            _linkBox.Background = System.Windows.Media.Brushes.Transparent;
            _linkBox.FontSize = 12.5;
            _linkBox.Foreground = CreateBrush("#111827");
            _linkBox.TextChanged += delegate
            {
                _settings.RawInput = _linkBox.Text;
                _settings.Save();
                ReparseInput();
                UpdateActionButtons();
            };
            inputWrap.Child = _linkBox;
            card1Body.Children.Add(inputWrap);

            _parseSummaryBanner = new Border();
            _parseSummaryBanner.CornerRadius = new CornerRadius(12);
            _parseSummaryBanner.Padding = new Thickness(12, 9, 12, 9);
            _parseSummaryBanner.Margin = new Thickness(0, 10, 0, 0);
            StackPanel sumStack = new StackPanel();
            _parseSummaryTitle = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.SemiBold };
            _parseSummaryDetail = new TextBlock { FontSize = 12, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2, 0, 0) };
            sumStack.Children.Add(_parseSummaryTitle);
            sumStack.Children.Add(_parseSummaryDetail);
            _parseSummaryBanner.Child = sumStack;
            card1Body.Children.Add(_parseSummaryBanner);

            root.Children.Add(CreateGlassCard(card1Body));

            // Card 2: Connection Strategy & Modes
            StackPanel card2Body = new StackPanel();
            _modeTitle = new TextBlock { FontSize = 14, FontWeight = FontWeights.SemiBold, Foreground = CreateBrush("#111827"), Margin = new Thickness(0, 0, 0, 8) };
            card2Body.Children.Add(_modeTitle);

            _strategyAutoRadio = new RadioButton { GroupName = "RouteStrategy", Margin = new Thickness(0, 2, 0, 6), FontSize = 12.5, Foreground = CreateBrush("#1F2937") };
            _strategyAutoRadio.Checked += delegate { OnStrategyChanged("auto"); };

            _strategyLanRadio = new RadioButton { GroupName = "RouteStrategy", Margin = new Thickness(0, 0, 0, 6), FontSize = 12.5, Foreground = CreateBrush("#1F2937") };
            _strategyLanRadio.Checked += delegate { OnStrategyChanged("lan"); };

            _strategyEasyTierRadio = new RadioButton { GroupName = "RouteStrategy", Margin = new Thickness(0, 0, 0, 10), FontSize = 12.5, Foreground = CreateBrush("#1F2937") };
            _strategyEasyTierRadio.Checked += delegate { OnStrategyChanged("easytier"); };

            card2Body.Children.Add(_strategyAutoRadio);
            card2Body.Children.Add(_strategyLanRadio);
            card2Body.Children.Add(_strategyEasyTierRadio);

            _useTunCheck = new CheckBox { FontSize = 12.5, Foreground = CreateBrush("#374151"), Margin = new Thickness(0, 2, 0, 6) };
            _useTunCheck.Checked += delegate
            {
                _settings.UseTunMode = true;
                _settings.Save();
                UpdateTargetUrlPreview();
            };
            _useTunCheck.Unchecked += delegate
            {
                _settings.UseTunMode = false;
                _settings.Save();
                UpdateTargetUrlPreview();
            };
            card2Body.Children.Add(_useTunCheck);

            _autoOpenCheck = new CheckBox { FontSize = 12.5, Foreground = CreateBrush("#374151") };
            _autoOpenCheck.Checked += delegate { _settings.AutoOpenDsm = true; _settings.Save(); };
            _autoOpenCheck.Unchecked += delegate { _settings.AutoOpenDsm = false; _settings.Save(); };
            card2Body.Children.Add(_autoOpenCheck);

            root.Children.Add(CreateGlassCard(card2Body));

            // Card 3: Live Tunnel Status & Actions
            StackPanel card3Body = new StackPanel();
            _liveSectionTitle = new TextBlock { FontSize = 14, FontWeight = FontWeights.SemiBold, Foreground = CreateBrush("#111827"), Margin = new Thickness(0, 0, 0, 10) };
            card3Body.Children.Add(_liveSectionTitle);

            Grid infoGrid = new Grid();
            infoGrid.Margin = new Thickness(0, 0, 0, 12);
            infoGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(110) });
            infoGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            infoGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            infoGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            infoGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            infoGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

            _localIpLabel = new TextBlock { FontSize = 12.5, Foreground = CreateBrush("#6B7280"), Margin = new Thickness(0, 3, 0, 3) };
            _localIpValue = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.Medium, Foreground = CreateBrush("#111827"), Margin = new Thickness(0, 3, 0, 3), Text = "—" };
            Grid.SetRow(_localIpLabel, 0); Grid.SetColumn(_localIpLabel, 0);
            Grid.SetRow(_localIpValue, 0); Grid.SetColumn(_localIpValue, 1);

            _routeLabel = new TextBlock { FontSize = 12.5, Foreground = CreateBrush("#6B7280"), Margin = new Thickness(0, 3, 0, 3) };
            _routeValue = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.Medium, Foreground = CreateBrush("#111827"), Margin = new Thickness(0, 3, 0, 3), Text = "—" };
            Grid.SetRow(_routeLabel, 1); Grid.SetColumn(_routeLabel, 0);
            Grid.SetRow(_routeValue, 1); Grid.SetColumn(_routeValue, 1);

            _dsmUrlLabel = new TextBlock { FontSize = 12.5, Foreground = CreateBrush("#6B7280"), Margin = new Thickness(0, 3, 0, 3), VerticalAlignment = VerticalAlignment.Center };
            _dsmUrlValue = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.Medium, Foreground = CreateBrush("#0F62FE"), Margin = new Thickness(0, 3, 8, 3), VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis, Text = "—" };
            _copyUrlButton = CreatePillButton("", false);
            _copyUrlButton.Padding = new Thickness(10, 3, 10, 3);
            _copyUrlButton.FontSize = 11.5;
            _copyUrlButton.Click += delegate
            {
                string url = CurrentDsmUrl();
                if (!string.IsNullOrEmpty(url))
                {
                    try { Clipboard.SetText(url); } catch { }
                }
            };
            Grid.SetRow(_dsmUrlLabel, 2); Grid.SetColumn(_dsmUrlLabel, 0);
            Grid.SetRow(_dsmUrlValue, 2); Grid.SetColumn(_dsmUrlValue, 1);
            Grid.SetRow(_copyUrlButton, 2); Grid.SetColumn(_copyUrlButton, 2);

            infoGrid.Children.Add(_localIpLabel);
            infoGrid.Children.Add(_localIpValue);
            infoGrid.Children.Add(_routeLabel);
            infoGrid.Children.Add(_routeValue);
            infoGrid.Children.Add(_dsmUrlLabel);
            infoGrid.Children.Add(_dsmUrlValue);
            infoGrid.Children.Add(_copyUrlButton);
            card3Body.Children.Add(infoGrid);

            StackPanel actionRow = new StackPanel { Orientation = Orientation.Horizontal };
            _connectButton = CreatePillButton("", true);
            _connectButton.Padding = new Thickness(24, 10, 24, 10);
            _connectButton.FontSize = 13.5;
            _connectButton.Margin = new Thickness(0, 0, 10, 0);
            _connectButton.Click += delegate
            {
                if (_isConnecting || _isConnected) StopConnection(false);
                else StartConnection();
            };

            _openDsmButton = CreatePillButton("", false);
            _openDsmButton.Padding = new Thickness(20, 10, 20, 10);
            _openDsmButton.FontSize = 13.5;
            _openDsmButton.Margin = new Thickness(0, 0, 10, 0);
            _openDsmButton.Click += delegate { OpenDsmInBrowser(CurrentDsmUrl()); };

            _openLanButton = CreatePillButton("", false);
            _openLanButton.Padding = new Thickness(16, 10, 16, 10);
            _openLanButton.FontSize = 12.5;
            _openLanButton.Visibility = Visibility.Collapsed;
            _openLanButton.Click += delegate { OpenDsmInBrowser(CurrentLanUrl()); };

            actionRow.Children.Add(_connectButton);
            actionRow.Children.Add(_openDsmButton);
            actionRow.Children.Add(_openLanButton);
            card3Body.Children.Add(actionRow);

            root.Children.Add(CreateGlassCard(card3Body));

            // Card 4: Collapsible Logs
            StackPanel logPanel = new StackPanel();
            _logExpander = new Expander();
            _logExpander.IsExpanded = false;
            _logExpander.Foreground = CreateBrush("#374151");
            _logExpander.FontSize = 13;

            StackPanel logInner = new StackPanel { Margin = new Thickness(0, 8, 0, 0) };
            _logTextBox = new TextBox();
            _logTextBox.IsReadOnly = true;
            _logTextBox.AcceptsReturn = true;
            _logTextBox.TextWrapping = TextWrapping.Wrap;
            _logTextBox.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            _logTextBox.Height = 130;
            _logTextBox.FontFamily = new System.Windows.Media.FontFamily("Consolas");
            _logTextBox.FontSize = 11.5;
            _logTextBox.Background = CreateBrush("#F9FAFB");
            _logTextBox.BorderBrush = CreateBrush("#E5E7EB");
            _logTextBox.BorderThickness = new Thickness(1);
            _logTextBox.Padding = new Thickness(8);

            _copyLogButton = CreatePillButton("", false);
            _copyLogButton.Padding = new Thickness(12, 5, 12, 5);
            _copyLogButton.FontSize = 12;
            _copyLogButton.HorizontalAlignment = HorizontalAlignment.Right;
            _copyLogButton.Margin = new Thickness(0, 8, 0, 0);
            _copyLogButton.Click += delegate
            {
                try { Clipboard.SetText(_logTextBox.Text ?? ""); } catch { }
            };

            logInner.Children.Add(_logTextBox);
            logInner.Children.Add(_copyLogButton);
            _logExpander.Content = logInner;
            logPanel.Children.Add(_logExpander);

            root.Children.Add(CreateGlassCard(logPanel, 10));
        }

        private void OnStrategyChanged(string strategy)
        {
            _settings.RouteStrategy = strategy;
            _settings.Save();
            UpdateTargetUrlPreview();
            UpdateActionButtons();
        }

        private void ApplyLocale()
        {
            Title = Bi("SynoHub 连接器", "SynoHub Connect");
            _titleText.Text = Bi("SynoHub 连接器", "SynoHub Connect");
            _subtitleText.Text = Bi("在家局域网直连、出门自动打洞打开 DSM（网页端自行登录）", "LAN direct at home, EasyTier away — opens DSM directly");
            _inputSectionTitle.Text = Bi("1. 分享链接或局域网地址", "1. Share Link or LAN Address");
            _pasteButton.Content = Bi("从剪贴板粘贴", "Paste");
            _clearButton.Content = Bi("清空", "Clear");
            _modeTitle.Text = Bi("2. 连接策略与模式", "2. Route & Mode");
            _strategyAutoRadio.Content = Bi("自动切换（推荐：优先局域网直连，连不上自动切 EasyTier 打洞）", "Auto Switch (Recommended: LAN first, EasyTier fallback)");
            _strategyLanRadio.Content = Bi("仅局域网直连（不启动 EasyTier 隧道）", "LAN Direct Only (no EasyTier)");
            _strategyEasyTierRadio.Content = Bi("强制 EasyTier 远程打洞", "Force EasyTier Remote Tunnel");
            _useTunCheck.Content = Bi("远程打洞时启用虚拟网卡模式（用于 \\\\虚拟IP 访问 SMB 共享盘，需管理员；不勾选已默认启用免提权 QUIC 满速上下行）", "Use Virtual NIC mode (for SMB \\\\VirtualIP, Admin required; unchecked already uses zero-UAC full-speed QUIC)");
            _autoOpenCheck.Content = Bi("连通后自动在浏览器打开 DSM", "Automatically open DSM in browser when connected");
            _liveSectionTitle.Text = Bi("3. 连接状态与入口", "3. Status & DSM");
            _localIpLabel.Text = Bi("当前连接方式：", "Connection:");
            _routeLabel.Text = Bi("路由与延迟：", "Route & Latency:");
            _dsmUrlLabel.Text = Bi("DSM 地址：", "DSM URL:");
            _copyUrlButton.Content = Bi("复制地址", "Copy");
            _openDsmButton.Content = Bi("打开 DSM", "Open DSM");
            _openLanButton.Content = Bi("局域网直开", "Open LAN");
            _logExpander.Header = Bi("查看运行日志", "Runtime Logs");
            _copyLogButton.Content = Bi("复制日志", "Copy Logs");

            if (!_isConnecting && !_isConnected)
            {
                SetStatusPill("#EEF0F4", "#9CA3AF", "#374151", Bi("未连接", "Disconnected"));
            }
        }

        private void ReparseInput()
        {
            string raw = (_linkBox.Text ?? "").Trim();
            if (raw.Length == 0)
            {
                _parsed = null;
                _parseSummaryBanner.Background = CreateBrush("#F3F4F6");
                _parseSummaryBanner.BorderBrush = CreateBrush("#E5E7EB");
                _parseSummaryBanner.BorderThickness = new Thickness(1);
                _parseSummaryTitle.Foreground = CreateBrush("#374151");
                _parseSummaryDetail.Foreground = CreateBrush("#6B7280");
                _parseSummaryTitle.Text = Bi("等待粘贴分享链接或局域网地址", "Waiting for share link or LAN address");
                _parseSummaryDetail.Text = Bi(
                    "支持手机 SynoHub 导出的「家人共享链接（synohub://join/...）」、JSON、TOML，或直接填群晖局域网地址（如 192.168.1.10:5000）。",
                    "Supports SynoHub invites (synohub://join/...), JSON, TOML, or a direct LAN address such as 192.168.1.10:5000.");
                UpdateTargetUrlPreview();
                return;
            }

            try
            {
                ParsedShareProfile p = ShareLinkParser.Parse(raw);
                _parsed = p;
                _parseSummaryBanner.Background = CreateBrush("#ECFDF5");
                _parseSummaryBanner.BorderBrush = CreateBrush("#A7F3D0");
                _parseSummaryBanner.BorderThickness = new Thickness(1);
                _parseSummaryTitle.Foreground = CreateBrush("#065F46");
                _parseSummaryDetail.Foreground = CreateBrush("#047857");

                _parseSummaryTitle.Text = Bi("已解析：", "Parsed: ") + p.Name + " (" + p.SourceFormat + ")";
                List<string> parts = new List<string>();
                if (p.HasLanTarget())
                {
                    parts.Add(Bi("局域网 ", "LAN ") + p.EffectiveScheme() + "://" + p.LanHost + ":" + p.LanPort);
                }
                if (p.HasValidTunnelTarget())
                {
                    parts.Add(Bi("远程 ", "Remote ") + p.EffectiveScheme() + "://" + p.NasVirtualIp + ":" + p.NasPort
                        + " (" + p.NetworkName + ", " + p.Peers.Count + Bi(" 节点", " peer(s)") + ", " + p.MaskedSecret() + ")");
                }
                _parseSummaryDetail.Text = string.Join("  |  ", parts.ToArray());
                UpdateTargetUrlPreview();
            }
            catch (Exception ex)
            {
                _parsed = null;
                _parseSummaryBanner.Background = CreateBrush("#FEF2F2");
                _parseSummaryBanner.BorderBrush = CreateBrush("#FECACA");
                _parseSummaryBanner.BorderThickness = new Thickness(1);
                _parseSummaryTitle.Foreground = CreateBrush("#991B1B");
                _parseSummaryDetail.Foreground = CreateBrush("#B91C1C");
                _parseSummaryTitle.Text = Bi("配置格式待检查", "Check link or address format");
                _parseSummaryDetail.Text = ex.Message;
                UpdateTargetUrlPreview();
            }
        }

        private void UpdateTargetUrlPreview()
        {
            string url = CurrentDsmUrl();
            _dsmUrlValue.Text = string.IsNullOrEmpty(url) ? "—" : url;
            _copyUrlButton.IsEnabled = !string.IsNullOrEmpty(url);

            string lan = CurrentLanUrl();
            _openLanButton.Visibility = !string.IsNullOrEmpty(lan) ? Visibility.Visible : Visibility.Collapsed;
        }

        private string CurrentDsmUrl()
        {
            if (_parsed == null) return "";
            if (_isConnected && _activeLanMode) return CurrentLanUrl();
            if (_isConnecting || _isConnected)
            {
                if (_activeUseTun) return _parsed.EffectiveScheme() + "://" + _parsed.NasVirtualIp + ":" + _parsed.NasPort;
                return _parsed.EffectiveScheme() + "://127.0.0.1:" + _activeLocalPort;
            }
            if (_settings.RouteStrategy == "lan" && _parsed.HasLanTarget()) return CurrentLanUrl();
            if (!_parsed.HasValidTunnelTarget() && _parsed.HasLanTarget()) return CurrentLanUrl();
            if (_settings.UseTunMode) return _parsed.EffectiveScheme() + "://" + _parsed.NasVirtualIp + ":" + _parsed.NasPort;
            return _parsed.EffectiveScheme() + "://127.0.0.1:" + _parsed.LocalForwardPort;
        }

        private string CurrentLanUrl()
        {
            if (_parsed == null || !_parsed.HasLanTarget()) return "";
            return _parsed.EffectiveScheme() + "://" + _parsed.LanHost + ":" + _parsed.LanPort;
        }

        private void UpdateActionButtons()
        {
            bool running = _isConnecting || _isConnected;
            _linkBox.IsReadOnly = running;
            _pasteButton.IsEnabled = !running;
            _clearButton.IsEnabled = !running;
            _strategyAutoRadio.IsEnabled = !running;
            _strategyLanRadio.IsEnabled = !running;
            _strategyEasyTierRadio.IsEnabled = !running;
            _useTunCheck.IsEnabled = !running && (_settings.RouteStrategy != "lan");

            if (running)
            {
                _connectButton.Content = _activeLanMode ? Bi("断开当前状态", "Disconnect") : Bi("断开连接", "Disconnect");
                _connectButton.Background = CreateBrush("#DC2626");
                _connectButton.Foreground = System.Windows.Media.Brushes.White;
                _connectButton.IsEnabled = true;
            }
            else
            {
                _connectButton.Content = _settings.RouteStrategy == "lan"
                    ? Bi("局域网直连并打开 DSM", "Connect LAN & Open DSM")
                    : Bi("连接并打开 DSM", "Connect & Open DSM");
                _connectButton.Background = CreateBrush("#111827");
                _connectButton.Foreground = System.Windows.Media.Brushes.White;
                _connectButton.IsEnabled = _parsed != null && _parsed.HasAnyTarget();
            }
            _openDsmButton.IsEnabled = (_isConnected || (_parsed != null && _parsed.HasLanTarget() && _settings.RouteStrategy == "lan"))
                && !string.IsNullOrEmpty(CurrentDsmUrl());
        }

        private void StartConnection()
        {
            if (_parsed == null || !_parsed.HasAnyTarget()) return;
            ParsedShareProfile profile = _parsed;
            string strategy = _settings.RouteStrategy ?? "auto";

            if (strategy == "lan" && !profile.HasLanTarget())
            {
                SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("无局域网地址", "No LAN host"));
                AppendLog(Bi("[LAN] 当前配置不包含局域网地址，无法使用仅局域网直连。", "[LAN] No LAN address in this share link."));
                return;
            }
            if (strategy == "easytier" && !profile.HasValidTunnelTarget())
            {
                SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("无 EasyTier 配置", "No EasyTier config"));
                AppendLog(Bi("[EasyTier] 当前配置不包含 EasyTier 远程节点信息。", "[EasyTier] No remote EasyTier config in this input."));
                return;
            }

            StopConnection(true);
            int seq = ++_connectionSeq;

            if ((strategy == "auto" || strategy == "lan") && profile.HasLanTarget())
            {
                _isConnecting = true;
                _isConnected = false;
                _activeLanMode = false;
                _autoOpenedThisRun = false;
                _localIpValue.Text = Bi("探测局域网中…", "Probing LAN…");
                _routeValue.Text = Bi("正在检测局域网群晖 " + profile.LanHost + ":" + profile.LanPort + "…",
                    "Checking LAN NAS " + profile.LanHost + ":" + profile.LanPort + "…");
                SetStatusPill("#FEF3C7", "#F59E0B", "#92400E", Bi("探测局域网…", "Probing LAN…"));
                UpdateTargetUrlPreview();
                UpdateActionButtons();

                string lanUrl = profile.EffectiveScheme() + "://" + profile.LanHost + ":" + profile.LanPort;
                AppendLog("[LAN Probe] Checking " + lanUrl + " ...");

                ThreadPool.QueueUserWorkItem(delegate
                {
                    int latencyMs;
                    bool lanOk = ProbeDsmLan(lanUrl, profile.LanHost, profile.LanPort, 1200, out latencyMs);

                    Dispatcher.BeginInvoke(new Action(delegate
                    {
                        if (_shuttingDown || seq != _connectionSeq || !_isConnecting) return;

                        if (lanOk)
                        {
                            _activeLanMode = true;
                            _isConnecting = false;
                            _isConnected = true;
                            _localIpValue.Text = Bi("局域网直连（未启动隧道）", "Direct LAN (no tunnel)");
                            _routeValue.Text = Bi("局域网直连 · ", "Direct LAN · ") + latencyMs + " ms";
                            SetStatusPill("#DCFCE7", "#16A34A", "#166534", Bi("局域网直连 · ", "LAN · ") + latencyMs + " ms");
                            UpdateTargetUrlPreview();
                            UpdateActionButtons();
                            AppendLog(string.Format("[LAN Probe] Reachable in {0} ms -> {1}", latencyMs, lanUrl));

                            if (_autoOpenCheck.IsChecked == true && !_autoOpenedThisRun)
                            {
                                _autoOpenedThisRun = true;
                                OpenDsmInBrowser(lanUrl);
                            }
                        }
                        else if (strategy == "lan")
                        {
                            _isConnecting = false;
                            _isConnected = false;
                            _localIpValue.Text = "—";
                            _routeValue.Text = Bi("未检测到局域网群晖（请切回「自动切换」）", "LAN NAS unreachable (switch to Auto)");
                            SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("局域网未连上", "LAN unreachable"));
                            UpdateActionButtons();
                            AppendLog("[LAN Probe] Unreachable on LAN.");
                        }
                        else if (profile.HasValidTunnelTarget())
                        {
                            AppendLog("[LAN Probe] Not on home LAN; falling back to EasyTier P2P tunnel...");
                            StartEasyTierTunnel(profile);
                        }
                        else
                        {
                            _isConnecting = false;
                            _isConnected = false;
                            _localIpValue.Text = "—";
                            _routeValue.Text = Bi("局域网不可达，且缺少 EasyTier 远程配置", "LAN unreachable and no EasyTier config");
                            SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("局域网未连上", "LAN unreachable"));
                            UpdateActionButtons();
                        }
                    }));
                });
                return;
            }

            StartEasyTierTunnel(profile);
        }

        private void StartEasyTierTunnel(ParsedShareProfile profile)
        {
            if (!profile.HasValidTunnelTarget())
            {
                _isConnecting = false;
                _isConnected = false;
                SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("无 EasyTier 配置", "No EasyTier config"));
                UpdateActionButtons();
                return;
            }

            bool useTun = _useTunCheck.IsChecked == true;
            if (useTun && !IsRunningAsAdmin())
            {
                _isConnecting = false;
                _isConnected = false;
                SetStatusPill("#EEF0F4", "#9CA3AF", "#374151", Bi("未连接", "Disconnected"));
                UpdateActionButtons();

                MessageBoxResult r = MessageBox.Show(
                    Bi("虚拟网卡模式（支持 SMB）需要 Windows 管理员权限来创建虚拟网卡。是否以管理员身份重新启动并自动连接？",
                       "Virtual NIC mode requires Administrator privileges on Windows. Relaunch elevated and connect now?"),
                    Bi("需要管理员权限", "Administrator Required"),
                    MessageBoxButton.YesNo,
                    MessageBoxImage.Information);
                if (r == MessageBoxResult.Yes)
                {
                    _settings.Save();
                    try
                    {
                        ProcessStartInfo psi = new ProcessStartInfo(Assembly.GetExecutingAssembly().Location);
                        psi.Arguments = "--auto-connect";
                        psi.Verb = "runas";
                        psi.UseShellExecute = true;
                        Process.Start(psi);
                        Application.Current.Shutdown();
                        return;
                    }
                    catch (Exception ex)
                    {
                        AppendLog("[UAC] " + ex.Message);
                    }
                }
                useTun = false;
                _useTunCheck.IsChecked = false;
                AppendLog(Bi("[UAC] 未授予管理员权限，自动回退到免提权 QUIC 满速端口转发模式", "[UAC] Elevation declined, falling back to zero-UAC full-speed QUIC port-forward mode."));
            }

            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            string coreExe = System.IO.Path.Combine(exeDir, "engine", "easytier-core.exe");
            if (!File.Exists(coreExe))
            {
                _isConnecting = false;
                _isConnected = false;
                UpdateActionButtons();
                MessageBox.Show(
                    Bi("未找到引擎文件：" + coreExe + "\n请将整个压缩包完整解压后再运行。",
                       "Missing engine binary: " + coreExe + "\nExtract the full ZIP folder before launching."),
                    Bi("缺少运行组件", "Missing Engine"),
                    MessageBoxButton.OK,
                    MessageBoxImage.Error);
                return;
            }

            _activeLanMode = false;
            _activeUseTun = useTun;
            _activeRpcPort = FindFreeTcpPort(15946);
            _activeLocalPort = useTun ? profile.NasPort : FindFreeTcpPort(profile.LocalForwardPort);
            _activeSecret = profile.NetworkSecret ?? "";
            _autoOpenedThisRun = false;

            string workDir = System.IO.Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SynoHubConnect",
                "runtime");
            Directory.CreateDirectory(workDir);
            _activeRuntimeConfigPath = System.IO.Path.Combine(workDir, "runtime.toml");

            string toml = ShareLinkParser.BuildRuntimeToml(profile, useTun, _activeLocalPort);
            File.WriteAllText(_activeRuntimeConfigPath, toml, new UTF8Encoding(false));

            _isConnecting = true;
            _isConnected = false;
            _localIpValue.Text = Bi("分配中…", "Allocating…");
            _routeValue.Text = Bi("正在连接中继节点…", "Connecting to relay peers…");
            SetStatusPill("#FEF3C7", "#F59E0B", "#92400E", Bi("打洞中…", "Connecting…"));
            UpdateTargetUrlPreview();
            UpdateActionButtons();

            AppendLog(string.Format("[EasyTier] Starting ({0}, rpc=127.0.0.1:{1}, target={2}:{3})",
                useTun ? "TUN" : "NoTun port-forward 127.0.0.1:" + _activeLocalPort,
                _activeRpcPort,
                profile.NasVirtualIp,
                profile.NasPort));

            ProcessStartInfo startInfo = new ProcessStartInfo();
            startInfo.FileName = coreExe;
            startInfo.WorkingDirectory = System.IO.Path.GetDirectoryName(coreExe);
            startInfo.Arguments = "--config-file \"" + _activeRuntimeConfigPath + "\" --rpc-portal \"127.0.0.1:" + _activeRpcPort + "\"";
            startInfo.UseShellExecute = false;
            startInfo.CreateNoWindow = true;
            startInfo.RedirectStandardOutput = true;
            startInfo.RedirectStandardError = true;
            startInfo.StandardOutputEncoding = Encoding.UTF8;
            startInfo.StandardErrorEncoding = Encoding.UTF8;
            startInfo.EnvironmentVariables["RUST_LOG"] = "warn,easytier::peers::peer_manager=info,easytier::tunnel::quic=info,easytier::gateway::socks5=info";

            try
            {
                _coreProcess = new Process();
                _coreProcess.StartInfo = startInfo;
                _coreProcess.EnableRaisingEvents = true;
                _coreProcess.OutputDataReceived += delegate(object s, DataReceivedEventArgs ev)
                {
                    if (!string.IsNullOrEmpty(ev.Data)) AppendLog(ev.Data);
                };
                _coreProcess.ErrorDataReceived += delegate(object s, DataReceivedEventArgs ev)
                {
                    if (!string.IsNullOrEmpty(ev.Data)) AppendLog("[ERR] " + ev.Data);
                };
                _coreProcess.Exited += delegate
                {
                    if (_shuttingDown) return;
                    Dispatcher.BeginInvoke(new Action(delegate
                    {
                        if ((_isConnecting || _isConnected) && !_activeLanMode)
                        {
                            AppendLog("[EasyTier] easytier-core.exe exited.");
                            _isConnecting = false;
                            _isConnected = false;
                            _pollTimer.Stop();
                            SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("已断开（检查日志）", "Stopped (see logs)"));
                            UpdateActionButtons();
                        }
                    }));
                };

                _coreProcess.Start();
                _jobGuard.Attach(_coreProcess);
                _coreProcess.BeginOutputReadLine();
                _coreProcess.BeginErrorReadLine();
                _pollTimer.Start();
            }
            catch (Exception ex)
            {
                _isConnecting = false;
                _isConnected = false;
                AppendLog("[Launch Failed] " + ex.Message);
                SetStatusPill("#FEE2E2", "#EF4444", "#991B1B", Bi("启动失败", "Launch failed"));
                UpdateActionButtons();
            }
        }

        private void StopConnection(bool silent)
        {
            _connectionSeq++;
            _pollTimer.Stop();
            Process p = _coreProcess;
            _coreProcess = null;
            if (p != null)
            {
                try
                {
                    if (!p.HasExited) p.Kill();
                }
                catch { }
                try { p.Dispose(); } catch { }
            }

            if (!string.IsNullOrEmpty(_activeRuntimeConfigPath) && File.Exists(_activeRuntimeConfigPath))
            {
                try { File.Delete(_activeRuntimeConfigPath); } catch { }
            }

            _activeLanMode = false;
            _isConnecting = false;
            _isConnected = false;
            _pollInFlight = false;

            if (!silent && !_shuttingDown)
            {
                _localIpValue.Text = "—";
                _routeValue.Text = "—";
                SetStatusPill("#EEF0F4", "#9CA3AF", "#374151", Bi("未连接", "Disconnected"));
                UpdateTargetUrlPreview();
                UpdateActionButtons();
                AppendLog("[SynoHubConnect] Disconnected.");
            }
        }

        private static bool ProbeDsmLan(string lanUrl, string host, int port, int timeoutMs, out int latencyMs)
        {
            latencyMs = 0;
            Stopwatch sw = Stopwatch.StartNew();
            try
            {
                ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
                string probeUrl = lanUrl.TrimEnd('/') + "/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Auth";
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(probeUrl);
                req.Method = "GET";
                req.Timeout = timeoutMs;
                req.ReadWriteTimeout = timeoutMs;
                req.AllowAutoRedirect = false;
                req.ServerCertificateValidationCallback = delegate { return true; };
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                {
                    using (StreamReader sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                    {
                        string body = sr.ReadToEnd();
                        sw.Stop();
                        latencyMs = Math.Max(1, (int)sw.ElapsedMilliseconds);
                        if (body.Contains("SYNO.API.Auth") || resp.StatusCode == HttpStatusCode.OK)
                        {
                            return true;
                        }
                    }
                }
            }
            catch (WebException ex)
            {
                if (ex.Response != null)
                {
                    // Reverse proxy / redirect / HTTP challenge on LAN still means host responded
                    sw.Stop();
                    latencyMs = Math.Max(1, (int)sw.ElapsedMilliseconds);
                    ex.Response.Close();
                    return true;
                }
            }
            catch
            {
            }

            // Fallback raw TCP check if DSM web UI is on non-standard path
            sw.Restart();
            if (CanConnectTcp(host, port, Math.Min(timeoutMs, 900)))
            {
                sw.Stop();
                latencyMs = Math.Max(1, (int)sw.ElapsedMilliseconds);
                return true;
            }
            return false;
        }

        private void OnPollTick(object sender, EventArgs e)
        {
            if (_pollInFlight || _activeLanMode || _coreProcess == null || _coreProcess.HasExited || _parsed == null) return;
            _pollInFlight = true;
            int rpcPort = _activeRpcPort;
            int localPort = _activeLocalPort;
            bool useTun = _activeUseTun;
            string nasVip = _parsed.NasVirtualIp;
            int nasPort = _parsed.NasPort;
            string cliExe = System.IO.Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "engine", "easytier-cli.exe");

            ThreadPool.QueueUserWorkItem(delegate
            {
                RouteSnapshot snap = new RouteSnapshot();
                try
                {
                    if (File.Exists(cliExe))
                    {
                        string nodeJson = RunCli(cliExe, "-p 127.0.0.1:" + rpcPort + " -o json node info");
                        string peerJson = RunCli(cliExe, "-p 127.0.0.1:" + rpcPort + " -o json peer list");
                        snap = ParseCliStatus(nodeJson, peerJson, nasVip);
                    }

                    if (snap.NasPeerOnline)
                    {
                        CanConnectTcp(useTun ? nasVip : "127.0.0.1", useTun ? nasPort : localPort, 800);
                    }
                }
                catch { }

                Dispatcher.BeginInvoke(new Action(delegate
                {
                    _pollInFlight = false;
                    if (_activeLanMode || _coreProcess == null || _coreProcess.HasExited || (!_isConnecting && !_isConnected)) return;

                    if (!string.IsNullOrEmpty(snap.LocalIpv4))
                    {
                        _localIpValue.Text = Bi("EasyTier ", "EasyTier ") + snap.LocalIpv4;
                    }

                    if (snap.NasPeerOnline)
                    {
                        _isConnecting = false;
                        _isConnected = true;

                        string routeDisplay;
                        if (snap.RouteKind == "p2p")
                        {
                            routeDisplay = Bi("P2P 直连", "P2P Direct");
                            SetStatusPill("#DCFCE7", "#16A34A", "#166534",
                                routeDisplay + (string.IsNullOrEmpty(snap.LatencyMs) ? "" : " · " + snap.LatencyMs));
                        }
                        else
                        {
                            routeDisplay = Bi("中继转发", "Relay");
                            SetStatusPill("#DBEAFE", "#2563EB", "#1E40AF",
                                routeDisplay + (string.IsNullOrEmpty(snap.LatencyMs) ? "" : " · " + snap.LatencyMs));
                        }
                        if (!string.IsNullOrEmpty(snap.RouteProtocol)) routeDisplay += " (" + snap.RouteProtocol + ")";
                        if (!string.IsNullOrEmpty(snap.LatencyMs)) routeDisplay += " · " + snap.LatencyMs;
                        _routeValue.Text = routeDisplay;

                        UpdateTargetUrlPreview();
                        UpdateActionButtons();

                        if (_autoOpenCheck.IsChecked == true && !_autoOpenedThisRun)
                        {
                            _autoOpenedThisRun = true;
                            OpenDsmInBrowser(CurrentDsmUrl());
                        }
                    }
                    else
                    {
                        _routeValue.Text = Bi("等待群晖节点上线…", "Waiting for NAS peer handshake…");
                    }
                }));
            });
        }

        private static string RunCli(string cliExe, string args)
        {
            ProcessStartInfo psi = new ProcessStartInfo(cliExe, args);
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            psi.RedirectStandardOutput = true;
            psi.RedirectStandardError = true;
            psi.StandardOutputEncoding = Encoding.UTF8;
            using (Process p = Process.Start(psi))
            {
                string output = p.StandardOutput.ReadToEnd();
                p.WaitForExit(1800);
                return output ?? "";
            }
        }

        private static RouteSnapshot ParseCliStatus(string nodeRaw, string peerRaw, string nasVirtualIp)
        {
            RouteSnapshot snap = new RouteSnapshot();

            string nodeTrim = (nodeRaw ?? "").Trim();
            if (nodeTrim.StartsWith("{") || nodeTrim.StartsWith("["))
            {
                try
                {
                    JavaScriptSerializer ser = new JavaScriptSerializer();
                    object obj = ser.DeserializeObject(nodeTrim);
                    string ip = FindFirstStringByKeys(obj, new string[] { "ipv4_addr", "ipv4", "ip" });
                    if (!string.IsNullOrEmpty(ip)) snap.LocalIpv4 = ip;
                }
                catch { }
            }
            if (string.IsNullOrEmpty(snap.LocalIpv4))
            {
                Match ipMatch = Regex.Match(nodeTrim, @"\b(\d{1,3}(?:\.\d{1,3}){3}(?:/\d{1,2})?)\b");
                if (ipMatch.Success && !ipMatch.Groups[1].Value.StartsWith("127."))
                {
                    snap.LocalIpv4 = ipMatch.Groups[1].Value;
                }
            }

            string peerTrim = (peerRaw ?? "").Trim();
            if (peerTrim.StartsWith("[") || peerTrim.StartsWith("{"))
            {
                try
                {
                    JavaScriptSerializer ser = new JavaScriptSerializer();
                    object parsed = ser.DeserializeObject(peerTrim);
                    List<Dictionary<string, object>> rows = new List<Dictionary<string, object>>();
                    CollectPeerObjects(parsed, rows);

                    Dictionary<string, object> best = null;
                    foreach (Dictionary<string, object> row in rows)
                    {
                        string ip = FindFirstStringByKeys(row, new string[] { "ipv4", "ipv4_addr" });
                        string host = FindFirstStringByKeys(row, new string[] { "hostname" }) ?? "";
                        string cost = (FindFirstStringByKeys(row, new string[] { "cost" }) ?? "").ToLowerInvariant();
                        if (cost.Contains("local")) continue;
                        if (host.StartsWith("PublicServer", StringComparison.OrdinalIgnoreCase)) continue;

                        if (!string.IsNullOrEmpty(nasVirtualIp) && !string.IsNullOrEmpty(ip) && ip.StartsWith(nasVirtualIp))
                        {
                            best = row;
                            break;
                        }
                        if (best == null && (!string.IsNullOrEmpty(ip) || !string.IsNullOrEmpty(cost)))
                        {
                            best = row;
                        }
                    }

                    if (best != null)
                    {
                        snap.NasPeerOnline = true;
                        string cost = (FindFirstStringByKeys(best, new string[] { "cost" }) ?? "").ToLowerInvariant();
                        snap.RouteKind = cost.Contains("p2p") ? "p2p" : "relay";
                        snap.RouteProtocol = FindFirstStringByKeys(best, new string[] { "tunnel_proto", "proto" }) ?? "";
                        string lat = FindFirstScalarByKeys(best, new string[] { "lat_ms", "latency" });
                        if (!string.IsNullOrEmpty(lat)) snap.LatencyMs = lat + (lat.EndsWith("ms") ? "" : " ms");
                    }
                }
                catch { }
            }
            return snap;
        }

        private static void CollectPeerObjects(object node, List<Dictionary<string, object>> dest)
        {
            if (node == null) return;
            object[] arr = node as object[];
            if (arr != null)
            {
                foreach (object item in arr) CollectPeerObjects(item, dest);
                return;
            }
            ArrayList al = node as ArrayList;
            if (al != null)
            {
                foreach (object item in al) CollectPeerObjects(item, dest);
                return;
            }
            Dictionary<string, object> dict = node as Dictionary<string, object>;
            if (dict != null)
            {
                if (dict.ContainsKey("cost") || dict.ContainsKey("ipv4") || dict.ContainsKey("hostname"))
                {
                    dest.Add(dict);
                }
                foreach (object val in dict.Values)
                {
                    if (val is object[] || val is ArrayList) CollectPeerObjects(val, dest);
                }
            }
        }

        private static string FindFirstStringByKeys(object node, string[] keys)
        {
            Dictionary<string, object> dict = node as Dictionary<string, object>;
            if (dict == null) return null;
            foreach (string key in keys)
            {
                object val;
                if (dict.TryGetValue(key, out val) && val is string)
                {
                    string s = ((string)val).Trim();
                    if (s.Length > 0) return s;
                }
            }
            foreach (object val in dict.Values)
            {
                if (val is Dictionary<string, object>)
                {
                    string nested = FindFirstStringByKeys(val, keys);
                    if (nested != null) return nested;
                }
            }
            return null;
        }

        private static string FindFirstScalarByKeys(object node, string[] keys)
        {
            Dictionary<string, object> dict = node as Dictionary<string, object>;
            if (dict == null) return null;
            foreach (string key in keys)
            {
                object val;
                if (dict.TryGetValue(key, out val) && val != null && !(val is Dictionary<string, object>))
                {
                    if (val is double) return Math.Round((double)val, 1).ToString();
                    string s = val.ToString().Trim();
                    if (s.Length > 0) return s;
                }
            }
            return null;
        }

        private static bool CanConnectTcp(string host, int port, int timeoutMs)
        {
            try
            {
                using (TcpClient client = new TcpClient())
                {
                    IAsyncResult ar = client.BeginConnect(host, port, null, null);
                    bool ok = ar.AsyncWaitHandle.WaitOne(timeoutMs);
                    if (!ok) return false;
                    client.EndConnect(ar);
                    return true;
                }
            }
            catch
            {
                return false;
            }
        }

        private void OpenDsmInBrowser(string url)
        {
            if (string.IsNullOrEmpty(url)) return;
            try
            {
                ProcessStartInfo psi = new ProcessStartInfo(url);
                psi.UseShellExecute = true;
                Process.Start(psi);
                AppendLog("[Browser] Opened " + url);
            }
            catch (Exception ex)
            {
                AppendLog("[Browser Error] " + ex.Message);
            }
        }

        private void AppendLog(string line)
        {
            string safe = ShareLinkParser.SanitizeLogLine(line, _activeSecret);
            lock (_logLock)
            {
                _logs.Add(DateTime.Now.ToString("HH:mm:ss ") + safe);
                if (_logs.Count > 240) _logs.RemoveAt(0);
            }
            if (_shuttingDown) return;
            Dispatcher.BeginInvoke(new Action(delegate
            {
                lock (_logLock)
                {
                    _logTextBox.Text = string.Join("\r\n", _logs.ToArray());
                }
                _logTextBox.ScrollToEnd();
            }));
        }

        private void SetStatusPill(string bgHex, string dotHex, string textHex, string label)
        {
            _statusBadge.Background = CreateBrush(bgHex);
            _statusDot.Fill = CreateBrush(dotHex);
            _statusBadgeText.Foreground = CreateBrush(textHex);
            _statusBadgeText.Text = label;
        }

        private static int FindFreeTcpPort(int preferred)
        {
            HashSet<int> used = new HashSet<int>();
            try
            {
                foreach (IPEndPoint ep in IPGlobalProperties.GetIPGlobalProperties().GetActiveTcpListeners())
                {
                    used.Add(ep.Port);
                }
            }
            catch { }

            for (int p = preferred; p < preferred + 40; p++)
            {
                if (p < 1024 || p > 65535 || used.Contains(p)) continue;
                try
                {
                    TcpListener probe = new TcpListener(IPAddress.Loopback, p);
                    probe.Start();
                    probe.Stop();
                    return p;
                }
                catch { }
            }

            TcpListener any = new TcpListener(IPAddress.Loopback, 0);
            any.Start();
            int freePort = ((IPEndPoint)any.LocalEndpoint).Port;
            any.Stop();
            return freePort;
        }

        private static bool IsRunningAsAdmin()
        {
            try
            {
                WindowsIdentity id = WindowsIdentity.GetCurrent();
                WindowsPrincipal principal = new WindowsPrincipal(id);
                return principal.IsInRole(WindowsBuiltInRole.Administrator);
            }
            catch
            {
                return false;
            }
        }

        private ImageSource LoadSelfIconSource()
        {
            try
            {
                string selfPath = Assembly.GetExecutingAssembly().Location;
                using (Icon ico = System.Drawing.Icon.ExtractAssociatedIcon(selfPath))
                {
                    if (ico == null) return null;
                    using (Bitmap bmp = ico.ToBitmap())
                    {
                        IntPtr hBitmap = bmp.GetHbitmap();
                        try
                        {
                            return Imaging.CreateBitmapSourceFromHBitmap(
                                hBitmap, IntPtr.Zero, Int32Rect.Empty, BitmapSizeOptions.FromEmptyOptions());
                        }
                        finally
                        {
                            DeleteObject(hBitmap);
                        }
                    }
                }
            }
            catch
            {
                return null;
            }
        }

        private static Border CreateGlassCard(UIElement child, double bottomMargin = 12)
        {
            Border card = new Border();
            card.Background = System.Windows.Media.Brushes.White;
            card.BorderBrush = CreateBrush("#E6E8EE");
            card.BorderThickness = new Thickness(1);
            card.CornerRadius = new CornerRadius(18);
            card.Padding = new Thickness(16, 14, 16, 14);
            card.Margin = new Thickness(0, 0, 0, bottomMargin);

            DropShadowEffect shadow = new DropShadowEffect();
            shadow.Color = Colors.Black;
            shadow.Opacity = 0.05;
            shadow.BlurRadius = 18;
            shadow.ShadowDepth = 2;
            shadow.Direction = 270;
            card.Effect = shadow;
            card.Child = child;
            return card;
        }

        private static Button CreatePillButton(string text, bool primary)
        {
            Button btn = new Button();
            btn.Content = text;
            btn.Cursor = Cursors.Hand;
            btn.FontWeight = FontWeights.SemiBold;
            btn.Background = primary ? CreateBrush("#111827") : CreateBrush("#F1F3F6");
            btn.Foreground = primary ? System.Windows.Media.Brushes.White : CreateBrush("#1F2937");
            btn.BorderBrush = primary ? CreateBrush("#111827") : CreateBrush("#E5E7EB");
            btn.BorderThickness = new Thickness(1);

            FrameworkElementFactory border = new FrameworkElementFactory(typeof(Border));
            border.SetValue(Border.CornerRadiusProperty, new CornerRadius(999));
            border.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Control.BackgroundProperty));
            border.SetValue(Border.BorderBrushProperty, new TemplateBindingExtension(Control.BorderBrushProperty));
            border.SetValue(Border.BorderThicknessProperty, new TemplateBindingExtension(Control.BorderThicknessProperty));
            border.SetValue(Border.PaddingProperty, new TemplateBindingExtension(Control.PaddingProperty));

            FrameworkElementFactory presenter = new FrameworkElementFactory(typeof(ContentPresenter));
            presenter.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Center);
            presenter.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
            border.AppendChild(presenter);

            ControlTemplate tpl = new ControlTemplate(typeof(Button));
            tpl.VisualTree = border;

            Trigger disabledTrigger = new Trigger { Property = UIElement.IsEnabledProperty, Value = false };
            disabledTrigger.Setters.Add(new Setter(UIElement.OpacityProperty, 0.45));
            tpl.Triggers.Add(disabledTrigger);

            Trigger hoverTrigger = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true };
            hoverTrigger.Setters.Add(new Setter(UIElement.OpacityProperty, 0.90));
            tpl.Triggers.Add(hoverTrigger);

            btn.Template = tpl;
            return btn;
        }

        private static SolidColorBrush CreateBrush(string hex)
        {
            System.Windows.Media.Color color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
            SolidColorBrush brush = new SolidColorBrush(color);
            brush.Freeze();
            return brush;
        }
    }

    public static class Program
    {
        [STAThread]
        public static void Main(string[] args)
        {
            bool autoConnect = args != null && args.Any(a => string.Equals(a, "--auto-connect", StringComparison.OrdinalIgnoreCase));
            Application app = new Application();
            app.ShutdownMode = ShutdownMode.OnMainWindowClose;
            MainWindow win = new MainWindow(autoConnect);
            app.MainWindow = win;
            app.Run(win);
        }
    }
}
