import unittest
import test_eighth_fixture as previous


class NinthFixtureTest(previous.EighthFixtureTest):
    fixture_folder = 'strong-blind'
    freeze_file = 'ninth-freeze.json'
    extra_exclusions = ('distinct-blind',)


if __name__ == '__main__': unittest.main()
