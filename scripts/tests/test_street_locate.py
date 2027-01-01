"""Only synthetic UI nodes and device metadata. No ADB or network access."""

import importlib.util
from pathlib import Path
import unittest
from unittest.mock import Mock

SCRIPT = Path(__file__).resolve().parents[1] / "verify-street-locate.py"
SPEC = importlib.util.spec_from_file_location("street_locate", SCRIPT)
CHECK = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CHECK)


class StreetLocateTest(unittest.TestCase):
    def test_unknown_targets_are_rejected_before_touching_a_device(self):
        call = Mock()
        for serial, name in [("real", "junrei-weak-position-test-37"), ("emulator-5554", "user")]:
            with self.assertRaises(RuntimeError):
                CHECK.check_device(call, serial, name, Path("unread"))
        call.assert_not_called()

    def test_mismatched_avd_is_rejected_before_checking_permissions(self):
        call = Mock(return_value="other\nOK")
        with self.assertRaises(RuntimeError):
            CHECK.check_device(call, "emulator-5554", "junrei-weak-position-test-37", Path("unread"))
        call.assert_called_once_with("emu", "avd", "name")

    def test_button_must_be_unambiguous_and_the_map_usable(self):
        button = '<node package="cn.anitabi.navigator" enabled="true" text="定位" bounds="[10,40][90,100]"/>'
        credit = '<node package="cn.anitabi.navigator" text="百度地图 · TEST"/>'
        def xml(content):
            return '<?xml version="1.0"?><hierarchy>' + content + '</hierarchy>done'
        self.assertEqual(CHECK.locate_button(xml(credit + button)), (50, 70))
        for content in (button, credit + button * 2, credit + button.replace("true", "false"),
                        credit + button + button.replace("定位", "重试街道图")):
            with self.assertRaises(RuntimeError):
                CHECK.locate_button(xml(content))

    def test_test_signed_entry_does_not_count_as_the_release(self):
        activity = "  ACTIVITY cn.anitabi.navigator.baidutest/cn.anitabi.navigator.MainActivity\n"
        dump = activity + "    com.baidu.mapapi.map.TextureMapView{aa01 V.E...... ...}\n"
        self.assertEqual("aa01", CHECK.street_view(dump, CHECK.FIELD))
        with self.assertRaises(RuntimeError):
            CHECK.street_view(dump)
        with self.assertRaises(RuntimeError):
            CHECK.street_view(dump.replace(".baidutest", ""), CHECK.FIELD)

    def test_a_passive_or_replaced_view_cannot_pass_as_the_original(self):
        activity = "  ACTIVITY cn.anitabi.navigator/.MainActivity\n"
        street = "    com.baidu.mapapi.map.TextureMapView{abc123 V.E...... ...}\n"
        for invalid in (activity, street, activity + street * 2, activity + street.replace("V.E", "V..")):
            with self.assertRaises(RuntimeError):
                CHECK.street_view(invalid)
        self.assertEqual("abc123", CHECK.street_view(activity + street))
        self.assertNotEqual("abc123", CHECK.street_view(activity + street.replace("abc123", "abc124")))

    def test_home_checks_both_the_activity_and_the_street_without_injecting_a_fix(self):
        page = "  ACTIVITY cn.anitabi.navigator/.MainActivity abc pid=512 user=0\n"
        dump = page + "    com.baidu.mapapi.map.TextureMapView{aa01 V.E...... ...}\n"
        ui = ('<?xml version="1.0"?><hierarchy><node package="cn.anitabi.navigator" text="测试行程"/>'
              '<node package="cn.anitabi.navigator" text="百度地图 · TEST"/></hierarchy>')
        desktop = "  topResumedActivity=ActivityRecord{def u0 launcher/.Home t4}\n"
        self.assertEqual("launcher", CHECK.resumed_package(dump + desktop))
        with self.assertRaises(RuntimeError):
            CHECK.resumed_package(dump)
        with unittest.mock.patch.object(CHECK.time, "sleep"):
            call = Mock(side_effect=[ui, dump] + ["", desktop, "", dump, ui, dump] * 3)
            self.assertEqual(3, len(CHECK.home_returns(call, CHECK.PACKAGE, "测试行程")))
            self.assertTrue(all("location" not in action.args for action in call.call_args_list))
            for wrong in (dump.replace("512", "1024"), dump.replace("abc", "def"), dump.replace("aa01", "cc02")):
                with self.assertRaises(RuntimeError):
                    CHECK.home_returns(Mock(side_effect=[ui, dump, "", desktop, "", wrong]), CHECK.PACKAGE, "测试行程")
            with self.assertRaises(RuntimeError):
                CHECK.home_returns(Mock(return_value=ui), CHECK.PACKAGE, "另一张卡片")
            still_here = desktop.replace("launcher", CHECK.PACKAGE)
            with self.assertRaises(RuntimeError):
                CHECK.home_returns(Mock(side_effect=[ui, dump, "", still_here]), CHECK.PACKAGE, "测试行程")
