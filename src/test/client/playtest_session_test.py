import unittest

from playtest_session import PortalFrame, nearest_portal


class PortalFrameTest(unittest.TestCase):
    def test_z_plane_offsets_point_toward_arrival(self) -> None:
        cells: list[list[int]] = [[10, 64, 20], [11, 64, 20], [10, 65, 20], [11, 65, 20], [10, 66, 20], [11, 66, 20]]
        frame: PortalFrame = PortalFrame(cells, 10.5, 17.0)
        self.assertFalse(frame.x_plane)
        self.assertEqual(64, frame.y)
        self.assertEqual((11, 17), frame.cell(3, 0))
        self.assertEqual((11, 23), frame.cell(-3, 0))
        self.assertEqual(0.0, frame.facing_yaw())

    def test_x_plane_walls_stay_off_the_plane(self) -> None:
        cells: list[list[int]] = [[5, 70, -3], [5, 70, -2], [5, 71, -3], [5, 71, -2]]
        frame: PortalFrame = PortalFrame(cells, 8.0, -2.0)
        self.assertTrue(frame.x_plane)
        for out in (3, -3):
            for side in (-1, 0, 1):
                wall_x, wall_z = frame.cell(out, side)
                self.assertGreaterEqual(abs(wall_x - 5), 2)
        self.assertEqual(90.0, frame.facing_yaw())

    def test_nearest_portal_filters_world(self) -> None:
        portals: list[dict] = [
            {"world": "minecraft:overworld", "id": "a", "cells": [[0, 64, 0]]},
            {"world": "minecraft:the_nether", "id": "b", "cells": [[100, 64, 0]]},
            {"world": "minecraft:the_nether", "id": "c", "cells": [[3, 64, 0]]},
        ]
        self.assertEqual("c", nearest_portal(portals, "nether", 0.0, 0.0)["id"])
        self.assertIsNone(nearest_portal(portals, "end", 0.0, 0.0))


if __name__ == "__main__":
    unittest.main()
